package io.github.heruoji.barrelkv.record;

import java.util.Objects;

public record LogRecord(String key, String value, long timestamp) {

    public LogRecord {
        Objects.requireNonNull(key, "key must not be null");
        // value is intentionally nullable: null == tombstone
    }

    public static LogRecord of(String key, String value, long timestamp) {
        Objects.requireNonNull(value, "value must not be null; use tombstone() to represent a delete");
        return new LogRecord(key, value, timestamp);
    }

    public static LogRecord tombstone(String key, long timestamp) {
        return new LogRecord(key, null, timestamp);
    }

    public boolean isTombstone() {
        return value == null;
    }
}
