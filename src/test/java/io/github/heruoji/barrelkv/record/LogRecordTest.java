package io.github.heruoji.barrelkv.record;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LogRecordTest {

    @Test
    void of_withNullKey_throwsNullPointerException() {
        assertThrows(NullPointerException.class, () -> LogRecord.of(null, "value", 1L));
    }

    @Test
    void of_withNullValue_throwsNullPointerException() {
        assertThrows(NullPointerException.class, () -> LogRecord.of("key", null, 1L));
    }

    @Test
    void tombstone_hasNullValueAndIsTombstoneTrue() {
        LogRecord record = LogRecord.tombstone("key", 1L);

        assertNull(record.value());
        assertTrue(record.isTombstone());
    }

    @Test
    void of_withEmptyStringValue_isNotTombstone() {
        LogRecord record = LogRecord.of("key", "", 1L);

        assertFalse(record.isTombstone());
        assertEquals("", record.value());
    }

    @Test
    void equalsAndHashCode_sameFieldsProduceEqualRecords() {
        LogRecord a = LogRecord.of("key", "value", 1L);
        LogRecord b = LogRecord.of("key", "value", 1L);

        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
    }

    @Test
    void equalsAndHashCode_differingTimestampAreNotEqual() {
        LogRecord a = LogRecord.of("key", "value", 1L);
        LogRecord b = LogRecord.of("key", "value", 2L);

        assertNotEquals(a, b);
    }
}
