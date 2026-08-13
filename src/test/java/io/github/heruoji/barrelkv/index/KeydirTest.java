package io.github.heruoji.barrelkv.index;

import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KeydirTest {

    @Test
    void put_thenGet_returnsSameEntry() {
        Keydir keydir = new Keydir();
        KeydirEntry entry = new KeydirEntry(1L, 42L, 100L);

        keydir.put("key", entry);

        assertEquals(Optional.of(entry), keydir.get("key"));
    }

    @Test
    void get_onAbsentKey_returnsEmpty() {
        assertEquals(Optional.empty(), new Keydir().get("missing"));
    }

    @Test
    void remove_thenGet_returnsEmpty() {
        Keydir keydir = new Keydir();
        keydir.put("key", new KeydirEntry(1L, 0L, 1L));

        keydir.remove("key");

        assertEquals(Optional.empty(), keydir.get("key"));
    }

    @Test
    void put_thenRemove_thenPutAgain_reAddsEntry() {
        Keydir keydir = new Keydir();
        KeydirEntry updated = new KeydirEntry(1L, 50L, 2L);

        keydir.put("key", new KeydirEntry(1L, 0L, 1L));
        keydir.remove("key");
        keydir.put("key", updated);

        assertEquals(Optional.of(updated), keydir.get("key"));
    }

    @Test
    void isEmptyAndSize_reflectContents() {
        Keydir keydir = new Keydir();
        assertTrue(keydir.isEmpty());
        assertEquals(0, keydir.size());

        keydir.put("key", new KeydirEntry(1L, 0L, 1L));

        assertFalse(keydir.isEmpty());
        assertEquals(1, keydir.size());
    }

    @Test
    void keys_reflectsPutsAndRemoves() {
        Keydir keydir = new Keydir();
        keydir.put("a", new KeydirEntry(1L, 0L, 1L));
        keydir.put("b", new KeydirEntry(1L, 10L, 2L));

        assertEquals(Set.of("a", "b"), keydir.keys());

        keydir.remove("a");

        assertEquals(Set.of("b"), keydir.keys());
    }

    @Test
    void keys_returnsDefensiveCopy_mutatingResultDoesNotAffectKeydir() {
        Keydir keydir = new Keydir();
        keydir.put("a", new KeydirEntry(1L, 0L, 1L));

        Set<String> keys = keydir.keys();
        keys.add("injected");
        keys.remove("a");

        assertEquals(Set.of("a"), keydir.keys());
    }
}
