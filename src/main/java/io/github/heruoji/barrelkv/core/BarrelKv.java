package io.github.heruoji.barrelkv.core;

import io.github.heruoji.barrelkv.exception.BarrelKvException;
import io.github.heruoji.barrelkv.index.Keydir;
import io.github.heruoji.barrelkv.index.KeydirEntry;
import io.github.heruoji.barrelkv.record.HintEntry;
import io.github.heruoji.barrelkv.record.LogRecord;
import io.github.heruoji.barrelkv.record.LogRecordSerializer;
import io.github.heruoji.barrelkv.storage.AppendResult;
import io.github.heruoji.barrelkv.storage.HintFileIO;
import io.github.heruoji.barrelkv.storage.LogFileSet;

import java.io.Closeable;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

public final class BarrelKv implements Closeable {

    private final LogFileSet logFileSet;
    private final Keydir keydir = new Keydir();
    private final ReadWriteLock lock = new ReentrantReadWriteLock();

    public BarrelKv(Path directory, long maxFileSizeBytes) {
        this.logFileSet = new LogFileSet(directory, maxFileSizeBytes);
        rebuildKeydir();
    }

    private void rebuildKeydir() {
        long activeFileId = logFileSet.currentFileId();
        for (long fileId : logFileSet.fileIds()) {
            if (fileId != activeFileId) {
                Optional<List<HintEntry>> hint = HintFileIO.readAll(logFileSet.hintPathFor(fileId));
                if (hint.isPresent()) {
                    for (HintEntry hintEntry : hint.get()) {
                        keydir.put(hintEntry.key(),
                                new KeydirEntry(fileId, hintEntry.recordOffset(), hintEntry.timestamp()));
                    }
                    continue; // Hintで復元済み。このファイルの全件読み込みはスキップする
                }
            }

            // アクティブファイル、またはHintが無い/信頼できない場合は既存のフルスキャンにフォールバックする
            ByteBuffer buffer = logFileSet.readFrom(fileId, 0, Integer.MAX_VALUE);
            while (buffer.hasRemaining()) {
                // このファイル内でのreadFrom(fileId, 0, ...)由来なので、bufferのpositionは
                // そのファイル内での絶対オフセットに一致する
                long recordOffset = buffer.position();
                Optional<LogRecord> decoded = LogRecordSerializer.decode(buffer);
                if (decoded.isEmpty()) {
                    break; // このファイルの末尾破損/切断。エラーではなく、次のファイルへ進む
                }
                LogRecord record = decoded.get();
                if (record.isTombstone()) {
                    keydir.remove(record.key());
                } else {
                    keydir.put(record.key(), new KeydirEntry(fileId, recordOffset, record.timestamp()));
                }
            }
        }
    }

    private Optional<LogRecord> readRecord(long fileId, long recordOffset) {
        ByteBuffer headerBuffer = logFileSet.readFrom(fileId, recordOffset, LogRecordSerializer.HEADER_SIZE);
        Optional<Integer> recordLength = LogRecordSerializer.peekRecordLength(headerBuffer);
        if (recordLength.isEmpty()) {
            return Optional.empty();
        }
        ByteBuffer recordBuffer = logFileSet.readFrom(fileId, recordOffset, recordLength.get());
        return LogRecordSerializer.decode(recordBuffer);
    }

    public void put(String key, String value) {
        lock.writeLock().lock();
        try {
            LogRecord record = LogRecord.of(key, value, System.currentTimeMillis());
            AppendResult result = logFileSet.append(record);
            keydir.put(key, new KeydirEntry(result.fileId(), result.offset(), record.timestamp()));
        } finally {
            lock.writeLock().unlock();
        }
    }

    public Optional<String> get(String key) {
        lock.readLock().lock();
        try {
            Optional<KeydirEntry> entry = keydir.get(key);
            if (entry.isEmpty()) {
                return Optional.empty();
            }
            return readRecord(entry.get().fileId(), entry.get().recordOffset()).map(LogRecord::value);
        } finally {
            lock.readLock().unlock();
        }
    }

    public Set<String> keys() {
        lock.readLock().lock();
        try {
            return keydir.keys();
        } finally {
            lock.readLock().unlock();
        }
    }

    public void delete(String key) {
        lock.writeLock().lock();
        try {
            LogRecord record = LogRecord.tombstone(key, System.currentTimeMillis());
            logFileSet.append(record);
            keydir.remove(key);
        } finally {
            lock.writeLock().unlock();
        }
    }

    public void compact() {
        lock.writeLock().lock();
        try {
            long activeFileId = logFileSet.currentFileId();
            List<Long> oldFileIds = logFileSet.fileIds().stream()
                    .filter(fileId -> fileId != activeFileId)
                    .toList();
            if (oldFileIds.isEmpty()) {
                return;
            }

            Set<Long> oldFileIdSet = new HashSet<>(oldFileIds);
            for (String key : keydir.keys()) {
                KeydirEntry entry = keydir.get(key)
                        .orElseThrow(() -> new BarrelKvException(
                                "keys() returned \"" + key + "\" but get() found nothing"));
                if (!oldFileIdSet.contains(entry.fileId())) {
                    continue; // すでに現在のアクティブファイルに存在する。何もしない
                }

                LogRecord record = readRecord(entry.fileId(), entry.recordOffset())
                        .orElseThrow(() -> new BarrelKvException(
                                "Compaction failed to read live record for key \"" + key + "\" at fileId="
                                        + entry.fileId() + ", offset=" + entry.recordOffset()));

                LogRecord rescued = LogRecord.of(key, record.value(), entry.timestamp());
                AppendResult result = logFileSet.append(rescued);
                keydir.put(key, new KeydirEntry(result.fileId(), result.offset(), entry.timestamp()));
            }

            logFileSet.deleteFiles(oldFileIds);
        } finally {
            lock.writeLock().unlock();
        }
    }

    private void writeHintFiles() {
        long activeFileId = logFileSet.currentFileId();

        Map<Long, List<HintEntry>> hintsByFileId = new HashMap<>();
        for (String key : keydir.keys()) {
            KeydirEntry entry = keydir.get(key)
                    .orElseThrow(() -> new BarrelKvException(
                            "keys() returned \"" + key + "\" but get() found nothing"));
            if (entry.fileId() == activeFileId) {
                continue; // アクティブファイルにはHintを書かない
            }
            hintsByFileId.computeIfAbsent(entry.fileId(), id -> new ArrayList<>())
                    .add(new HintEntry(key, entry.recordOffset(), entry.timestamp()));
        }

        for (long fileId : logFileSet.fileIds()) {
            if (fileId == activeFileId) {
                continue;
            }
            List<HintEntry> entries = hintsByFileId.getOrDefault(fileId, List.of());
            HintFileIO.write(logFileSet.hintPathFor(fileId), entries);
        }
    }

    @Override
    public void close() {
        lock.writeLock().lock();
        try {
            try {
                writeHintFiles();
            } finally {
                logFileSet.close();
            }
        } finally {
            lock.writeLock().unlock();
        }
    }
}
