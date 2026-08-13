package io.github.heruoji.barrelkv.storage;

import io.github.heruoji.barrelkv.exception.BarrelKvException;
import io.github.heruoji.barrelkv.record.LogRecord;
import io.github.heruoji.barrelkv.record.LogRecordSerializer;

import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

public final class ActiveLogFile implements Closeable {

    private final Path path;
    private final FileChannel channel;

    public ActiveLogFile(Path path) {
        this.path = path;
        try {
            this.channel = FileChannel.open(path,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.READ,
                    StandardOpenOption.WRITE);
        } catch (IOException e) {
            throw new BarrelKvException("Failed to open active log file: " + path, e);
        }
    }

    public long append(LogRecord record) {
        byte[] bytes = LogRecordSerializer.encode(record);
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        try {
            long offset = channel.size();
            while (buffer.hasRemaining()) {
                channel.write(buffer, offset + buffer.position());
            }
            channel.force(false);
            return offset;
        } catch (IOException e) {
            throw new BarrelKvException("Failed to append record to active log file: " + path, e);
        }
    }

    public long size() {
        try {
            return channel.size();
        } catch (IOException e) {
            throw new BarrelKvException("Failed to get size of active log file: " + path, e);
        }
    }

    public ByteBuffer readFrom(long offset) {
        return readFrom(offset, Integer.MAX_VALUE);
    }

    // ByteBuffer.allocate は int しか取れないため、offset から読める量は1回の呼び出しにつき
    // 最大 Integer.MAX_VALUE バイト(約2GB)に制限される。ログローテーション(Step5)実装後は
    // アクティブファイル自体がこのサイズを超えない前提になる想定。
    public ByteBuffer readFrom(long offset, int maxLength) {
        try {
            long fileSize = channel.size();
            long remaining = fileSize - offset;
            if (remaining <= 0) {
                return ByteBuffer.allocate(0);
            }
            int length = (int) Math.min(remaining, (long) maxLength);
            ByteBuffer buffer = ByteBuffer.allocate(length);
            while (buffer.hasRemaining()) {
                int bytesRead = channel.read(buffer, offset + buffer.position());
                if (bytesRead < 0) {
                    break;
                }
            }
            buffer.flip();
            return buffer;
        } catch (IOException e) {
            throw new BarrelKvException("Failed to read from active log file: " + path, e);
        }
    }

    @Override
    public void close() {
        try {
            channel.close();
        } catch (IOException e) {
            throw new BarrelKvException("Failed to close active log file: " + path, e);
        }
    }
}
