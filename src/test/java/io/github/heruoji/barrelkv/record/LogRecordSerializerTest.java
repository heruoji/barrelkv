package io.github.heruoji.barrelkv.record;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LogRecordSerializerTest {

    private static final int HEADER_SIZE = 20;

    @Test
    void encodeThenDecode_normalRecord_roundTripsExactly() {
        LogRecord original = LogRecord.of("key", "value", 12345L);

        byte[] encoded = LogRecordSerializer.encode(original);
        Optional<LogRecord> decoded = LogRecordSerializer.decode(encoded);

        assertTrue(decoded.isPresent());
        assertEquals(original, decoded.get());
    }

    @Test
    void encodeThenDecode_emptyStringValue_isNotTombstoneAfterDecode() {
        LogRecord original = LogRecord.of("key", "", 12345L);

        byte[] encoded = LogRecordSerializer.encode(original);
        Optional<LogRecord> decoded = LogRecordSerializer.decode(encoded);

        assertTrue(decoded.isPresent());
        assertFalse(decoded.get().isTombstone());
        assertEquals("", decoded.get().value());
    }

    @Test
    void encode_normalRecord_producesExpectedByteLength() {
        LogRecord record = LogRecord.of("key", "value", 12345L);
        byte[] keyBytes = "key".getBytes(StandardCharsets.UTF_8);
        byte[] valueBytes = "value".getBytes(StandardCharsets.UTF_8);

        byte[] encoded = LogRecordSerializer.encode(record);

        assertEquals(HEADER_SIZE + keyBytes.length + valueBytes.length, encoded.length);
    }

    @Test
    void encodeThenDecode_tombstone_roundTripsWithNullValue() {
        LogRecord original = LogRecord.tombstone("key", 12345L);

        byte[] encoded = LogRecordSerializer.encode(original);
        Optional<LogRecord> decoded = LogRecordSerializer.decode(encoded);

        assertTrue(decoded.isPresent());
        assertNull(decoded.get().value());
        assertTrue(decoded.get().isTombstone());
        assertEquals(original, decoded.get());
    }

    @Test
    void encode_tombstone_writesValueSizeMinusOneAndNoValueBytes() {
        LogRecord record = LogRecord.tombstone("key", 12345L);
        byte[] keyBytes = "key".getBytes(StandardCharsets.UTF_8);

        byte[] encoded = LogRecordSerializer.encode(record);

        ByteBuffer buffer = ByteBuffer.wrap(encoded).order(ByteOrder.BIG_ENDIAN);
        buffer.getInt();
        buffer.getLong();
        buffer.getInt();
        int valueSize = buffer.getInt();

        assertEquals(-1, valueSize);
        assertEquals(HEADER_SIZE + keyBytes.length, encoded.length);
    }

    @Test
    void decode_bitFlipInKeyBytes_returnsEmpty() {
        byte[] encoded = LogRecordSerializer.encode(LogRecord.of("key", "value", 12345L));
        int keyBytesOffset = HEADER_SIZE;
        encoded[keyBytesOffset] ^= 0x01;

        assertTrue(LogRecordSerializer.decode(encoded).isEmpty());
    }

    @Test
    void decode_bitFlipInValueBytes_returnsEmpty() {
        LogRecord record = LogRecord.of("key", "value", 12345L);
        byte[] encoded = LogRecordSerializer.encode(record);
        int valueBytesOffset = HEADER_SIZE + "key".getBytes(StandardCharsets.UTF_8).length;
        encoded[valueBytesOffset] ^= 0x01;

        assertTrue(LogRecordSerializer.decode(encoded).isEmpty());
    }

    @Test
    void decode_bitFlipInTimestampField_returnsEmpty() {
        byte[] encoded = LogRecordSerializer.encode(LogRecord.of("key", "value", 12345L));
        int timestampOffset = 4;
        encoded[timestampOffset] ^= 0x01;

        assertTrue(LogRecordSerializer.decode(encoded).isEmpty());
    }

    @Test
    void decode_emptyBuffer_returnsEmpty() {
        assertTrue(LogRecordSerializer.decode(new byte[0]).isEmpty());
    }

    @Test
    void decode_truncatedBeforeFullHeader_returnsEmpty() {
        byte[] encoded = LogRecordSerializer.encode(LogRecord.of("key", "value", 12345L));

        assertTrue(LogRecordSerializer.decode(Arrays.copyOfRange(encoded, 0, 3)).isEmpty());
        assertTrue(LogRecordSerializer.decode(Arrays.copyOfRange(encoded, 0, HEADER_SIZE - 1)).isEmpty());
    }

    @Test
    void decode_truncatedMidKeyBytes_returnsEmpty() {
        byte[] encoded = LogRecordSerializer.encode(LogRecord.of("key", "value", 12345L));
        int keyBytesLength = "key".getBytes(StandardCharsets.UTF_8).length;
        int cutLength = HEADER_SIZE + keyBytesLength - 1;

        assertTrue(LogRecordSerializer.decode(Arrays.copyOfRange(encoded, 0, cutLength)).isEmpty());
    }

    @Test
    void decode_truncatedMidValueBytes_returnsEmpty() {
        byte[] encoded = LogRecordSerializer.encode(LogRecord.of("key", "value", 12345L));
        int keyBytesLength = "key".getBytes(StandardCharsets.UTF_8).length;
        int valueBytesLength = "value".getBytes(StandardCharsets.UTF_8).length;
        int cutLength = HEADER_SIZE + keyBytesLength + valueBytesLength - 1;

        assertTrue(LogRecordSerializer.decode(Arrays.copyOfRange(encoded, 0, cutLength)).isEmpty());
    }

    @Test
    void decode_corruptNegativeKeySize_returnsEmptyWithoutThrowing() {
        byte[] encoded = LogRecordSerializer.encode(LogRecord.of("key", "value", 12345L));
        ByteBuffer buffer = ByteBuffer.wrap(encoded).order(ByteOrder.BIG_ENDIAN);
        int keySizeOffset = 4 + 8;
        buffer.putInt(keySizeOffset, -5);

        assertTrue(LogRecordSerializer.decode(encoded).isEmpty());
    }

    @Test
    void decode_onFailure_bufferPositionIsRestored() {
        byte[] encoded = LogRecordSerializer.encode(LogRecord.of("key", "value", 12345L));
        byte[] truncated = Arrays.copyOfRange(encoded, 0, HEADER_SIZE - 1);
        ByteBuffer buffer = ByteBuffer.wrap(truncated);
        int posBefore = buffer.position();

        Optional<LogRecord> result = LogRecordSerializer.decode(buffer);

        assertTrue(result.isEmpty());
        assertEquals(posBefore, buffer.position());
    }

    @Test
    void peekRecordLength_normalRecord_returnsHeaderPlusKeyPlusValueLength() {
        LogRecord record = LogRecord.of("key", "value", 12345L);
        byte[] encoded = LogRecordSerializer.encode(record);

        Optional<Integer> length = LogRecordSerializer.peekRecordLength(ByteBuffer.wrap(encoded));

        assertEquals(Optional.of(encoded.length), length);
    }

    @Test
    void peekRecordLength_tombstone_returnsHeaderPlusKeyLengthOnly() {
        LogRecord record = LogRecord.tombstone("key", 12345L);
        byte[] encoded = LogRecordSerializer.encode(record);

        Optional<Integer> length = LogRecordSerializer.peekRecordLength(ByteBuffer.wrap(encoded));

        assertEquals(Optional.of(encoded.length), length);
    }

    @Test
    void peekRecordLength_insufficientHeaderBytes_returnsEmpty() {
        byte[] encoded = LogRecordSerializer.encode(LogRecord.of("key", "value", 12345L));
        byte[] truncatedHeader = Arrays.copyOfRange(encoded, 0, HEADER_SIZE - 1);

        assertTrue(LogRecordSerializer.peekRecordLength(ByteBuffer.wrap(truncatedHeader)).isEmpty());
    }

    @Test
    void peekRecordLength_corruptNegativeKeySize_returnsEmpty() {
        byte[] encoded = LogRecordSerializer.encode(LogRecord.of("key", "value", 12345L));
        ByteBuffer buffer = ByteBuffer.wrap(encoded).order(ByteOrder.BIG_ENDIAN);
        int keySizeOffset = 4 + 8;
        buffer.putInt(keySizeOffset, -5);

        assertTrue(LogRecordSerializer.peekRecordLength(ByteBuffer.wrap(encoded)).isEmpty());
    }

    @Test
    void peekRecordLength_doesNotConsumeBuffer() {
        byte[] encoded = LogRecordSerializer.encode(LogRecord.of("key", "value", 12345L));
        ByteBuffer buffer = ByteBuffer.wrap(encoded);
        int posBefore = buffer.position();

        LogRecordSerializer.peekRecordLength(buffer);

        assertEquals(posBefore, buffer.position());
    }

    @Test
    void decode_onSuccess_positionAdvancesExactlyToNextRecord() {
        byte[] first = LogRecordSerializer.encode(LogRecord.of("key1", "value1", 1L));
        byte[] second = LogRecordSerializer.encode(LogRecord.of("key2", "value2", 2L));

        ByteBuffer buffer = ByteBuffer.allocate(first.length + second.length);
        buffer.put(first);
        buffer.put(second);
        buffer.flip();

        Optional<LogRecord> decodedFirst = LogRecordSerializer.decode(buffer);
        assertTrue(decodedFirst.isPresent());
        assertEquals(second.length, buffer.remaining());

        Optional<LogRecord> decodedSecond = LogRecordSerializer.decode(buffer);
        assertTrue(decodedSecond.isPresent());
        assertEquals(0, buffer.remaining());
    }
}
