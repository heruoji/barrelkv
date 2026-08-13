package io.github.heruoji.barrelkv.storage;

import io.github.heruoji.barrelkv.exception.BarrelKvException;
import io.github.heruoji.barrelkv.record.HintEntry;
import io.github.heruoji.barrelkv.record.HintEntrySerializer;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public final class HintFileIO {

    private HintFileIO() {
    }

    public static void write(Path path, List<HintEntry> entries) {
        List<byte[]> encoded = entries.stream().map(HintEntrySerializer::encode).toList();
        int totalSize = encoded.stream().mapToInt(bytes -> bytes.length).sum();

        ByteBuffer buffer = ByteBuffer.allocate(totalSize);
        for (byte[] bytes : encoded) {
            buffer.put(bytes);
        }

        try {
            Files.write(path, buffer.array());
        } catch (IOException e) {
            throw new BarrelKvException("Failed to write hint file: " + path, e);
        }
    }

    public static Optional<List<HintEntry>> readAll(Path path) {
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(path);
        } catch (IOException e) {
            return Optional.empty();
        }

        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        List<HintEntry> entries = new ArrayList<>();
        while (buffer.hasRemaining()) {
            Optional<HintEntry> decoded = HintEntrySerializer.decode(buffer);
            if (decoded.isEmpty()) {
                return Optional.empty();
            }
            entries.add(decoded.get());
        }
        return Optional.of(entries);
    }
}
