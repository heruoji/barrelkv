package io.github.heruoji.barrelkv.record;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.zip.CRC32;

public final class HintEntrySerializer {

    private static final int CRC_SIZE = Integer.BYTES;
    private static final int TIMESTAMP_SIZE = Long.BYTES;
    private static final int RECORD_OFFSET_SIZE = Long.BYTES;
    private static final int KEY_SIZE_FIELD = Integer.BYTES;
    public static final int HEADER_SIZE = CRC_SIZE + TIMESTAMP_SIZE + RECORD_OFFSET_SIZE + KEY_SIZE_FIELD;

    private HintEntrySerializer() {
    }

    public static byte[] encode(HintEntry entry) {
        byte[] keyBytes = entry.key().getBytes(StandardCharsets.UTF_8);
        byte[] payload = buildPayload(entry.timestamp(), entry.recordOffset(), keyBytes);

        CRC32 crc32 = new CRC32();
        crc32.update(payload);
        int crc = (int) crc32.getValue();

        ByteBuffer buffer = ByteBuffer.allocate(CRC_SIZE + payload.length).order(ByteOrder.BIG_ENDIAN);
        buffer.putInt(crc);
        buffer.put(payload);
        return buffer.array();
    }

    public static Optional<HintEntry> decode(byte[] bytes) {
        return decode(ByteBuffer.wrap(bytes));
    }

    public static Optional<HintEntry> decode(ByteBuffer buffer) {
        buffer.mark();

        if (buffer.remaining() < HEADER_SIZE) {
            buffer.reset();
            return Optional.empty();
        }

        int crc = buffer.getInt();
        long timestamp = buffer.getLong();
        long recordOffset = buffer.getLong();
        int keySize = buffer.getInt();

        if (keySize < 0) {
            buffer.reset();
            return Optional.empty();
        }

        if (buffer.remaining() < keySize) {
            buffer.reset();
            return Optional.empty();
        }

        byte[] keyBytes = new byte[keySize];
        buffer.get(keyBytes);

        byte[] payload = buildPayload(timestamp, recordOffset, keyBytes);
        CRC32 crc32 = new CRC32();
        crc32.update(payload);
        int computedCrc = (int) crc32.getValue();

        if (computedCrc != crc) {
            buffer.reset();
            return Optional.empty();
        }

        String key = new String(keyBytes, StandardCharsets.UTF_8);
        return Optional.of(new HintEntry(key, recordOffset, timestamp));
    }

    private static byte[] buildPayload(long timestamp, long recordOffset, byte[] keyBytes) {
        ByteBuffer payload = ByteBuffer
                .allocate(TIMESTAMP_SIZE + RECORD_OFFSET_SIZE + KEY_SIZE_FIELD + keyBytes.length)
                .order(ByteOrder.BIG_ENDIAN);
        payload.putLong(timestamp);
        payload.putLong(recordOffset);
        payload.putInt(keyBytes.length);
        payload.put(keyBytes);
        return payload.array();
    }
}
