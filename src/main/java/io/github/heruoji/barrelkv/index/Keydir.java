package io.github.heruoji.barrelkv.index;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

public final class Keydir {

    private final Map<String, KeydirEntry> entries = new HashMap<>();

    public void put(String key, KeydirEntry entry) {
        entries.put(key, entry);
    }

    public void remove(String key) {
        entries.remove(key);
    }

    public Optional<KeydirEntry> get(String key) {
        return Optional.ofNullable(entries.get(key));
    }

    public Set<String> keys() {
        return new HashSet<>(entries.keySet());
    }

    public int size() {
        return entries.size();
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }
}
