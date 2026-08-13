package io.github.heruoji.barrelkv.record;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HintEntrySerializerTest {

    private static final int HEADER_SIZE = 24;

    @Test
    void encodeThenDecode_normalEntry_roundTripsExactly() {
        HintEntry original = new HintEntry("key", 12345L, 999L);

        byte[] encoded = HintEntrySerializer.encode(original);
        Optional<HintEntry> decoded = HintEntrySerializer.decode(encoded);

        assertTrue(decoded.isPresent());
        assertEquals(original, decoded.get());
    }

    @Test
    void encode_normalEntry_producesExpectedByteLength() {
        HintEntry entry = new HintEntry("key", 12345L, 999L);
        byte[] keyBytes = "key".getBytes(StandardCharsets.UTF_8);

        byte[] encoded = HintEntrySerializer.encode(entry);

        assertEquals(HEADER_SIZE + keyBytes.length, encoded.length);
    }

    @Test
    void decode_bitFlipInKeyBytes_returnsEmpty() {
        byte[] encoded = HintEntrySerializer.encode(new HintEntry("key", 12345L, 999L));
        int keyBytesOffset = HEADER_SIZE;
        encoded[keyBytesOffset] ^= 0x01;

        assertTrue(HintEntrySerializer.decode(encoded).isEmpty());
    }

    @Test
    void decode_bitFlipInTimestampField_returnsEmpty() {
        byte[] encoded = HintEntrySerializer.encode(new HintEntry("key", 12345L, 999L));
        int timestampOffset = 4;
        encoded[timestampOffset] ^= 0x01;

        assertTrue(HintEntrySerializer.decode(encoded).isEmpty());
    }

    @Test
    void decode_bitFlipInRecordOffsetField_returnsEmpty() {
        byte[] encoded = HintEntrySerializer.encode(new HintEntry("key", 12345L, 999L));
        int recordOffsetOffset = 4 + 8;
        encoded[recordOffsetOffset] ^= 0x01;

        assertTrue(HintEntrySerializer.decode(encoded).isEmpty());
    }

    @Test
    void decode_emptyBuffer_returnsEmpty() {
        assertTrue(HintEntrySerializer.decode(new byte[0]).isEmpty());
    }

    @Test
    void decode_truncatedBeforeFullHeader_returnsEmpty() {
        byte[] encoded = HintEntrySerializer.encode(new HintEntry("key", 12345L, 999L));

        assertTrue(HintEntrySerializer.decode(Arrays.copyOfRange(encoded, 0, 3)).isEmpty());
        assertTrue(HintEntrySerializer.decode(Arrays.copyOfRange(encoded, 0, HEADER_SIZE - 1)).isEmpty());
    }

    @Test
    void decode_truncatedMidKeyBytes_returnsEmpty() {
        byte[] encoded = HintEntrySerializer.encode(new HintEntry("key", 12345L, 999L));
        int keyBytesLength = "key".getBytes(StandardCharsets.UTF_8).length;
        int cutLength = HEADER_SIZE + keyBytesLength - 1;

        assertTrue(HintEntrySerializer.decode(Arrays.copyOfRange(encoded, 0, cutLength)).isEmpty());
    }

    @Test
    void decode_corruptNegativeKeySize_returnsEmptyWithoutThrowing() {
        byte[] encoded = HintEntrySerializer.encode(new HintEntry("key", 12345L, 999L));
        ByteBuffer buffer = ByteBuffer.wrap(encoded).order(ByteOrder.BIG_ENDIAN);
        int keySizeOffset = 4 + 8 + 8;
        buffer.putInt(keySizeOffset, -5);

        assertTrue(HintEntrySerializer.decode(encoded).isEmpty());
    }

    @Test
    void decode_onFailure_bufferPositionIsRestored() {
        byte[] encoded = HintEntrySerializer.encode(new HintEntry("key", 12345L, 999L));
        byte[] truncated = Arrays.copyOfRange(encoded, 0, HEADER_SIZE - 1);
        ByteBuffer buffer = ByteBuffer.wrap(truncated);
        int posBefore = buffer.position();

        Optional<HintEntry> result = HintEntrySerializer.decode(buffer);

        assertTrue(result.isEmpty());
        assertEquals(posBefore, buffer.position());
    }

    @Test
    void decode_onSuccess_positionAdvancesExactlyToNextEntry() {
        byte[] first = HintEntrySerializer.encode(new HintEntry("key1", 0L, 1L));
        byte[] second = HintEntrySerializer.encode(new HintEntry("key2", 100L, 2L));

        ByteBuffer buffer = ByteBuffer.allocate(first.length + second.length);
        buffer.put(first);
        buffer.put(second);
        buffer.flip();

        Optional<HintEntry> decodedFirst = HintEntrySerializer.decode(buffer);
        assertTrue(decodedFirst.isPresent());
        assertEquals(second.length, buffer.remaining());

        Optional<HintEntry> decodedSecond = HintEntrySerializer.decode(buffer);
        assertTrue(decodedSecond.isPresent());
        assertEquals(0, buffer.remaining());
    }
}
