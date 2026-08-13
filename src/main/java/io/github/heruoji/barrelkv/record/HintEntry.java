package io.github.heruoji.barrelkv.record;

import java.util.Objects;

public record HintEntry(String key, long recordOffset, long timestamp) {

    public HintEntry {
        Objects.requireNonNull(key, "key must not be null");
    }
}
