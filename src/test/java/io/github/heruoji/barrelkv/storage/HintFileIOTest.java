package io.github.heruoji.barrelkv.storage;

import io.github.heruoji.barrelkv.record.HintEntry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HintFileIOTest {

    @Test
    void writeThenReadAll_multipleEntries_roundTripsInOrder(@TempDir Path tempDir) {
        Path path = tempDir.resolve("test.hint");
        List<HintEntry> entries = List.of(
                new HintEntry("a", 0L, 1L),
                new HintEntry("b", 100L, 2L),
                new HintEntry("c", 250L, 3L));

        HintFileIO.write(path, entries);
        Optional<List<HintEntry>> result = HintFileIO.readAll(path);

        assertEquals(Optional.of(entries), result);
    }

    @Test
    void readAll_nonexistentPath_returnsEmptyOptional(@TempDir Path tempDir) {
        Path path = tempDir.resolve("missing.hint");

        assertEquals(Optional.empty(), HintFileIO.readAll(path));
    }

    @Test
    void readAll_corruptedLastEntry_returnsEmptyOptional(@TempDir Path tempDir) throws IOException {
        Path path = tempDir.resolve("test.hint");
        HintFileIO.write(path, List.of(new HintEntry("a", 0L, 1L), new HintEntry("b", 10L, 2L)));

        byte[] bytes = Files.readAllBytes(path);
        bytes[bytes.length - 1] ^= 0x01;
        Files.write(path, bytes);

        assertEquals(Optional.empty(), HintFileIO.readAll(path));
    }

    @Test
    void readAll_zeroEntries_returnsPresentEmptyList_distinctFromUnusable(@TempDir Path tempDir) {
        Path validEmptyHint = tempDir.resolve("empty.hint");
        Path missingHint = tempDir.resolve("missing.hint");
        HintFileIO.write(validEmptyHint, List.of());

        Optional<List<HintEntry>> validResult = HintFileIO.readAll(validEmptyHint);
        Optional<List<HintEntry>> missingResult = HintFileIO.readAll(missingHint);

        assertTrue(validResult.isPresent());
        assertTrue(validResult.get().isEmpty());
        assertTrue(missingResult.isEmpty());
    }
}
