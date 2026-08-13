package io.github.heruoji.barrelkv.storage;

import io.github.heruoji.barrelkv.exception.BarrelKvException;
import io.github.heruoji.barrelkv.record.LogRecord;

import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

public final class LogFileSet implements Closeable {

    private static final long INITIAL_FILE_ID = 1L;
    private static final String FILE_NAME_FORMAT = "%019d.log";
    private static final String HINT_FILE_NAME_FORMAT = "%019d.hint";
    private static final Pattern FILE_NAME_PATTERN = Pattern.compile("(\\d{19})\\.log");

    private final Path directory;
    private final long maxFileSizeBytes;
    private final NavigableMap<Long, ActiveLogFile> filesById = new TreeMap<>();
    private long currentFileId;

    public LogFileSet(Path directory, long maxFileSizeBytes) {
        this.directory = directory;
        this.maxFileSizeBytes = maxFileSizeBytes;
        try {
            Files.createDirectories(directory);
        } catch (IOException e) {
            throw new BarrelKvException("Failed to create log directory: " + directory, e);
        }

        List<Long> existingIds = scanExistingFileIds();
        if (existingIds.isEmpty()) {
            currentFileId = INITIAL_FILE_ID;
            filesById.put(currentFileId, new ActiveLogFile(pathFor(currentFileId)));
        } else {
            for (long fileId : existingIds) {
                filesById.put(fileId, new ActiveLogFile(pathFor(fileId)));
            }
            currentFileId = existingIds.get(existingIds.size() - 1);
        }
    }

    public AppendResult append(LogRecord record) {
        long fileId = currentFileId;
        ActiveLogFile active = filesById.get(fileId);
        long offset = active.append(record);
        if (active.size() >= maxFileSizeBytes) {
            rotate();
        }
        return new AppendResult(fileId, offset);
    }

    public ByteBuffer readFrom(long fileId, long offset, int maxLength) {
        ActiveLogFile file = filesById.get(fileId);
        if (file == null) {
            throw new BarrelKvException("No open log file for file id " + fileId + " in " + directory);
        }
        return file.readFrom(offset, maxLength);
    }

    public List<Long> fileIds() {
        return new ArrayList<>(filesById.keySet());
    }

    public long currentFileId() {
        return currentFileId;
    }

    public Path hintPathFor(long fileId) {
        return directory.resolve(String.format(HINT_FILE_NAME_FORMAT, fileId));
    }

    public void deleteFiles(Collection<Long> fileIds) {
        for (long fileId : fileIds) {
            if (fileId == currentFileId) {
                throw new BarrelKvException(
                        "Cannot delete the current active log file (id " + fileId + ") in " + directory);
            }
            if (!filesById.containsKey(fileId)) {
                throw new BarrelKvException("No open log file for file id " + fileId + " in " + directory);
            }
        }
        for (long fileId : fileIds) {
            ActiveLogFile file = filesById.remove(fileId);
            file.close();
            try {
                Files.delete(pathFor(fileId));
            } catch (IOException e) {
                throw new BarrelKvException("Failed to delete log file id " + fileId + " in " + directory, e);
            }
            try {
                Files.deleteIfExists(hintPathFor(fileId));
            } catch (IOException e) {
                // ヒントファイル削除の失敗は致命的ではない: このfileIdは既にfileIds()から
                // 除外されているため二度と参照されず、孤立したファイルが残るだけ(ディスク容量の問題のみ)
            }
        }
    }

    @Override
    public void close() {
        BarrelKvException firstFailure = null;
        for (ActiveLogFile file : filesById.values()) {
            try {
                file.close();
            } catch (BarrelKvException e) {
                if (firstFailure == null) {
                    firstFailure = e;
                }
            }
        }
        if (firstFailure != null) {
            throw firstFailure;
        }
    }

    private void rotate() {
        long nextFileId = currentFileId + 1;
        filesById.put(nextFileId, new ActiveLogFile(pathFor(nextFileId)));
        currentFileId = nextFileId;
    }

    private Path pathFor(long fileId) {
        return directory.resolve(String.format(FILE_NAME_FORMAT, fileId));
    }

    private List<Long> scanExistingFileIds() {
        try (Stream<Path> entries = Files.list(directory)) {
            return entries
                    .map(path -> FILE_NAME_PATTERN.matcher(path.getFileName().toString()))
                    .filter(Matcher::matches)
                    .map(matcher -> Long.parseLong(matcher.group(1)))
                    .sorted()
                    .toList();
        } catch (IOException e) {
            throw new BarrelKvException("Failed to list log directory: " + directory, e);
        }
    }
}
