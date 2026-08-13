package io.github.heruoji.barrelkv.record;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.zip.CRC32;

public final class LogRecordSerializer {

    private static final int CRC_SIZE = Integer.BYTES;
    private static final int TIMESTAMP_SIZE = Long.BYTES;
    private static final int KEY_SIZE_FIELD = Integer.BYTES;
    private static final int VALUE_SIZE_FIELD = Integer.BYTES;
    public static final int HEADER_SIZE = CRC_SIZE + TIMESTAMP_SIZE + KEY_SIZE_FIELD + VALUE_SIZE_FIELD;
    private static final int TOMBSTONE_VALUE_SIZE = -1;

    private LogRecordSerializer() {
    }

    public static byte[] encode(LogRecord record) {
        byte[] keyBytes = record.key().getBytes(StandardCharsets.UTF_8);
        boolean tombstone = record.isTombstone();
        byte[] valueBytes = tombstone ? new byte[0] : record.value().getBytes(StandardCharsets.UTF_8);
        int valueSize = tombstone ? TOMBSTONE_VALUE_SIZE : valueBytes.length;

        byte[] payload = buildPayload(record.timestamp(), keyBytes, valueSize, valueBytes);

        CRC32 crc32 = new CRC32();
        crc32.update(payload);
        int crc = (int) crc32.getValue();

        ByteBuffer buffer = ByteBuffer.allocate(CRC_SIZE + payload.length).order(ByteOrder.BIG_ENDIAN);
        buffer.putInt(crc);
        buffer.put(payload);
        return buffer.array();
    }

    public static Optional<LogRecord> decode(byte[] bytes) {
        return decode(ByteBuffer.wrap(bytes));
    }

    public static Optional<LogRecord> decode(ByteBuffer buffer) {
        buffer.mark();

        if (buffer.remaining() < HEADER_SIZE) {
            buffer.reset();
            return Optional.empty();
        }

        int crc = buffer.getInt();
        long timestamp = buffer.getLong();
        int keySize = buffer.getInt();
        int valueSize = buffer.getInt();

        if (keySize < 0 || valueSize < TOMBSTONE_VALUE_SIZE) {
            buffer.reset();
            return Optional.empty();
        }

        int valueBytesLen = (valueSize == TOMBSTONE_VALUE_SIZE) ? 0 : valueSize;
        long needed = (long) keySize + valueBytesLen;

        if (buffer.remaining() < needed) {
            buffer.reset();
            return Optional.empty();
        }

        byte[] keyBytes = new byte[keySize];
        buffer.get(keyBytes);
        byte[] valueBytes = new byte[valueBytesLen];
        buffer.get(valueBytes);

        byte[] payload = buildPayload(timestamp, keyBytes, valueSize, valueBytes);
        CRC32 crc32 = new CRC32();
        crc32.update(payload);
        int computedCrc = (int) crc32.getValue();

        if (computedCrc != crc) {
            buffer.reset();
            return Optional.empty();
        }

        String key = new String(keyBytes, StandardCharsets.UTF_8);
        String value = (valueSize == TOMBSTONE_VALUE_SIZE) ? null : new String(valueBytes, StandardCharsets.UTF_8);
        return Optional.of(new LogRecord(key, value, timestamp));
    }

    public static Optional<Integer> peekRecordLength(ByteBuffer buffer) {
        buffer.mark();

        if (buffer.remaining() < HEADER_SIZE) {
            buffer.reset();
            return Optional.empty();
        }

        buffer.getInt();
        buffer.getLong();
        int keySize = buffer.getInt();
        int valueSize = buffer.getInt();
        buffer.reset();

        if (keySize < 0 || valueSize < TOMBSTONE_VALUE_SIZE) {
            return Optional.empty();
        }

        int valueBytesLen = (valueSize == TOMBSTONE_VALUE_SIZE) ? 0 : valueSize;
        return Optional.of(HEADER_SIZE + keySize + valueBytesLen);
    }

    private static byte[] buildPayload(long timestamp, byte[] keyBytes, int valueSize, byte[] valueBytes) {
        ByteBuffer payload = ByteBuffer
                .allocate(TIMESTAMP_SIZE + KEY_SIZE_FIELD + VALUE_SIZE_FIELD + keyBytes.length + valueBytes.length)
                .order(ByteOrder.BIG_ENDIAN);
        payload.putLong(timestamp);
        payload.putInt(keyBytes.length);
        payload.putInt(valueSize);
        payload.put(keyBytes);
        payload.put(valueBytes);
        return payload.array();
    }
}
