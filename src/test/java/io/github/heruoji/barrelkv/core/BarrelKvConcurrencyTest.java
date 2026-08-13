package io.github.heruoji.barrelkv.core;

import io.github.heruoji.barrelkv.record.LogRecord;
import io.github.heruoji.barrelkv.record.LogRecordSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class BarrelKvConcurrencyTest {

    private static final int THREAD_COUNT = 8;
    private static final int OPS_PER_THREAD = 50;

    @Test
    void put_fromMultipleThreads_allKeysCorrectlyStored(@TempDir Path tempDir) throws Exception {
        try (BarrelKv db = new BarrelKv(tempDir, Long.MAX_VALUE)) {
            try (ExecutorService executor = Executors.newFixedThreadPool(THREAD_COUNT)) {
                List<Future<?>> futures = new ArrayList<>();
                for (int t = 0; t < THREAD_COUNT; t++) {
                    int threadIndex = t;
                    futures.add(executor.submit(() -> {
                        for (int i = 0; i < OPS_PER_THREAD; i++) {
                            db.put("t" + threadIndex + "-k" + i, "v" + i);
                        }
                        return null;
                    }));
                }
                for (Future<?> future : futures) {
                    future.get(30, TimeUnit.SECONDS);
                }
            }

            for (int t = 0; t < THREAD_COUNT; t++) {
                for (int i = 0; i < OPS_PER_THREAD; i++) {
                    assertEquals(Optional.of("v" + i), db.get("t" + t + "-k" + i));
                }
            }
        }
    }

    @Test
    void get_fromMultipleThreads_concurrentReadsAllReturnCorrectValues(@TempDir Path tempDir) throws Exception {
        int keyCount = 100;

        try (BarrelKv db = new BarrelKv(tempDir, Long.MAX_VALUE)) {
            for (int i = 0; i < keyCount; i++) {
                db.put("k" + i, "v" + i);
            }

            try (ExecutorService executor = Executors.newFixedThreadPool(THREAD_COUNT)) {
                List<Future<?>> futures = new ArrayList<>();
                for (int t = 0; t < THREAD_COUNT; t++) {
                    futures.add(executor.submit(() -> {
                        for (int i = 0; i < keyCount; i++) {
                            assertEquals(Optional.of("v" + i), db.get("k" + i));
                        }
                        return null;
                    }));
                }
                for (Future<?> future : futures) {
                    future.get(30, TimeUnit.SECONDS);
                }
            }
        }
    }

    @Test
    void get_concurrentWithCompact_neverThrowsAndDataStaysConsistent(@TempDir Path tempDir) throws Exception {
        int keyCount = 10;
        int recordLength = LogRecordSerializer.encode(LogRecord.of("k0", "v0", 0L)).length;
        long threshold = 3L * recordLength; // 複数回のローテーションを起こし、compactionに実際の仕事を作る

        try (BarrelKv db = new BarrelKv(tempDir, threshold)) {
            for (int i = 0; i < keyCount; i++) {
                db.put("k" + i, "v" + i);
            }

            AtomicBoolean stop = new AtomicBoolean(false);
            AtomicReference<Throwable> readerError = new AtomicReference<>();
            Thread reader = new Thread(() -> {
                while (!stop.get()) {
                    for (int i = 0; i < keyCount; i++) {
                        try {
                            Optional<String> value = db.get("k" + i);
                            if (!Optional.of("v" + i).equals(value)) {
                                readerError.set(new AssertionError("wrong value for k" + i + ": " + value));
                                return;
                            }
                        } catch (Throwable t) {
                            readerError.set(t);
                            return;
                        }
                    }
                }
            });
            reader.start();

            for (int round = 0; round < 5; round++) {
                db.compact();
            }

            stop.set(true);
            reader.join(30_000);

            assertNull(readerError.get());
        }
    }
}
