package io.github.heruoji.barrelkv.storage;

import io.github.heruoji.barrelkv.exception.BarrelKvException;
import io.github.heruoji.barrelkv.record.LogRecord;
import io.github.heruoji.barrelkv.record.LogRecordSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedChannelException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ActiveLogFileTest {

    @Test
    void append_singleRecord_writesBytesMatchingSerializerEncode(@TempDir Path tempDir) throws IOException {
        Path path = tempDir.resolve("active.log");
        LogRecord record = LogRecord.of("key", "value", 12345L);

        try (ActiveLogFile activeLogFile = new ActiveLogFile(path)) {
            activeLogFile.append(record);
        }

        byte[] fileBytes = Files.readAllBytes(path);
        assertArrayEquals(LogRecordSerializer.encode(record), fileBytes);
    }

    @Test
    void append_singleRecord_returnsZeroOffsetForFirstWrite(@TempDir Path tempDir) {
        Path path = tempDir.resolve("active.log");
        LogRecord record = LogRecord.of("key", "value", 12345L);

        try (ActiveLogFile activeLogFile = new ActiveLogFile(path)) {
            long offset = activeLogFile.append(record);
            assertEquals(0L, offset);
        }
    }

    @Test
    void append_multipleRecordsIncludingTombstone_offsetsMatchActualPositions(@TempDir Path tempDir) {
        Path path = tempDir.resolve("active.log");
        LogRecord recordA = LogRecord.of("key1", "value1", 1L);
        LogRecord recordB = LogRecord.of("key2", "value2", 2L);
        LogRecord tombstoneC = LogRecord.tombstone("key3", 3L);

        long offsetA;
        long offsetB;
        long offsetC;
        try (ActiveLogFile activeLogFile = new ActiveLogFile(path)) {
            offsetA = activeLogFile.append(recordA);
            offsetB = activeLogFile.append(recordB);
            offsetC = activeLogFile.append(tombstoneC);
        }

        assertEquals(0L, offsetA);
        assertEquals(LogRecordSerializer.encode(recordA).length, offsetB);
        assertEquals(offsetB + LogRecordSerializer.encode(recordB).length, offsetC);
    }

    @Test
    void append_multipleRecords_decodedSequentiallyFromFileReproduceOriginalRecords(@TempDir Path tempDir)
            throws IOException {
        Path path = tempDir.resolve("active.log");
        LogRecord recordA = LogRecord.of("key1", "value1", 1L);
        LogRecord recordB = LogRecord.of("key2", "value2", 2L);
        LogRecord tombstoneC = LogRecord.tombstone("key3", 3L);

        try (ActiveLogFile activeLogFile = new ActiveLogFile(path)) {
            activeLogFile.append(recordA);
            activeLogFile.append(recordB);
            activeLogFile.append(tombstoneC);
        }

        ByteBuffer buffer = ByteBuffer.wrap(Files.readAllBytes(path));
        List<LogRecord> decoded = new ArrayList<>();
        while (buffer.hasRemaining()) {
            Optional<LogRecord> result = LogRecordSerializer.decode(buffer);
            assertTrue(result.isPresent());
            decoded.add(result.get());
        }

        assertEquals(List.of(recordA, recordB, tombstoneC), decoded);
    }

    @Test
    void constructor_reopeningExistingFileWithPriorRecords_appendsWithoutTruncating(@TempDir Path tempDir)
            throws IOException {
        Path path = tempDir.resolve("active.log");
        LogRecord recordA = LogRecord.of("key1", "value1", 1L);
        LogRecord recordB = LogRecord.of("key2", "value2", 2L);

        try (ActiveLogFile first = new ActiveLogFile(path)) {
            first.append(recordA);
        }
        try (ActiveLogFile second = new ActiveLogFile(path)) {
            second.append(recordB);
        }

        byte[] expected = concat(LogRecordSerializer.encode(recordA), LogRecordSerializer.encode(recordB));
        assertArrayEquals(expected, Files.readAllBytes(path));
    }

    @Test
    void append_afterReturn_isVisibleToIndependentFileHandleWithoutClosing(@TempDir Path tempDir) throws IOException {
        Path path = tempDir.resolve("active.log");
        LogRecord record = LogRecord.of("key", "value", 12345L);

        try (ActiveLogFile activeLogFile = new ActiveLogFile(path)) {
            activeLogFile.append(record);

            byte[] bytesFromDisk = Files.readAllBytes(path);
            assertTrue(bytesFromDisk.length > 0);
            assertEquals(Optional.of(record), LogRecordSerializer.decode(bytesFromDisk));
        }
    }

    @Test
    void constructor_parentDirectoryDoesNotExist_throwsBarrelKvException(@TempDir Path tempDir) {
        Path badPath = tempDir.resolve("missing-subdir/active.log");

        assertThrows(BarrelKvException.class, () -> new ActiveLogFile(badPath));
    }

    @Test
    void constructor_pathIsExistingDirectory_throwsBarrelKvException(@TempDir Path tempDir) throws IOException {
        Path dirPath = tempDir.resolve("iamadir");
        Files.createDirectory(dirPath);

        assertThrows(BarrelKvException.class, () -> new ActiveLogFile(dirPath));
    }

    @Test
    void append_afterClose_throwsBarrelKvException(@TempDir Path tempDir) {
        Path path = tempDir.resolve("active.log");
        ActiveLogFile activeLogFile = new ActiveLogFile(path);
        activeLogFile.close();

        BarrelKvException exception = assertThrows(BarrelKvException.class,
                () -> activeLogFile.append(LogRecord.of("key", "value", 1L)));
        assertInstanceOf(ClosedChannelException.class, exception.getCause());
    }

    @Test
    void close_calledTwice_doesNotThrow(@TempDir Path tempDir) {
        Path path = tempDir.resolve("active.log");
        ActiveLogFile activeLogFile = new ActiveLogFile(path);

        activeLogFile.close();
        assertDoesNotThrow(activeLogFile::close);
    }

    @Test
    void size_onEmptyFile_isZero(@TempDir Path tempDir) {
        Path path = tempDir.resolve("active.log");

        try (ActiveLogFile activeLogFile = new ActiveLogFile(path)) {
            assertEquals(0L, activeLogFile.size());
        }
    }

    @Test
    void size_afterAppends_reflectsTotalBytesWritten(@TempDir Path tempDir) {
        Path path = tempDir.resolve("active.log");
        LogRecord recordA = LogRecord.of("key1", "value1", 1L);
        LogRecord recordB = LogRecord.of("key2", "value2", 2L);

        try (ActiveLogFile activeLogFile = new ActiveLogFile(path)) {
            activeLogFile.append(recordA);
            activeLogFile.append(recordB);

            long expected = LogRecordSerializer.encode(recordA).length + LogRecordSerializer.encode(recordB).length;
            assertEquals(expected, activeLogFile.size());
        }
    }

    @Test
    void readFrom_zero_afterAppendingRecords_returnsAllBytesReadyForDecoding(@TempDir Path tempDir) {
        Path path = tempDir.resolve("active.log");
        LogRecord recordA = LogRecord.of("key1", "value1", 1L);
        LogRecord recordB = LogRecord.of("key2", "value2", 2L);

        try (ActiveLogFile activeLogFile = new ActiveLogFile(path)) {
            activeLogFile.append(recordA);
            activeLogFile.append(recordB);

            ByteBuffer buffer = activeLogFile.readFrom(0);

            assertEquals(Optional.of(recordA), LogRecordSerializer.decode(buffer));
            assertEquals(Optional.of(recordB), LogRecordSerializer.decode(buffer));
            assertFalse(buffer.hasRemaining());
        }
    }

    @Test
    void readFrom_nonZeroOffset_returnsOnlyTailStartingAtThatRecord(@TempDir Path tempDir) {
        Path path = tempDir.resolve("active.log");
        LogRecord recordA = LogRecord.of("key1", "value1", 1L);
        LogRecord recordB = LogRecord.of("key2", "value2", 2L);

        try (ActiveLogFile activeLogFile = new ActiveLogFile(path)) {
            activeLogFile.append(recordA);
            long offsetB = activeLogFile.append(recordB);

            ByteBuffer buffer = activeLogFile.readFrom(offsetB);

            assertEquals(Optional.of(recordB), LogRecordSerializer.decode(buffer));
            assertFalse(buffer.hasRemaining());
        }
    }

    @Test
    void readFrom_offsetEqualsCurrentFileSize_returnsEmptyBuffer(@TempDir Path tempDir) {
        Path path = tempDir.resolve("active.log");
        LogRecord record = LogRecord.of("key", "value", 1L);

        try (ActiveLogFile activeLogFile = new ActiveLogFile(path)) {
            long offset = activeLogFile.append(record);
            long endOfFile = offset + LogRecordSerializer.encode(record).length;

            assertFalse(activeLogFile.readFrom(endOfFile).hasRemaining());
        }
    }

    @Test
    void readFrom_onEmptyFile_returnsEmptyBuffer(@TempDir Path tempDir) {
        Path path = tempDir.resolve("active.log");

        try (ActiveLogFile activeLogFile = new ActiveLogFile(path)) {
            assertFalse(activeLogFile.readFrom(0).hasRemaining());
        }
    }

    @Test
    void readFrom_afterClose_throwsBarrelKvException(@TempDir Path tempDir) {
        Path path = tempDir.resolve("active.log");
        ActiveLogFile activeLogFile = new ActiveLogFile(path);
        activeLogFile.close();

        BarrelKvException exception = assertThrows(BarrelKvException.class, () -> activeLogFile.readFrom(0));
        assertInstanceOf(ClosedChannelException.class, exception.getCause());
    }

    @Test
    void readFrom_withMaxLength_returnsOnlyRequestedBytesNotWholeRemainder(@TempDir Path tempDir) {
        Path path = tempDir.resolve("active.log");
        LogRecord recordA = LogRecord.of("key1", "value1", 1L);
        LogRecord recordB = LogRecord.of("key2", "value2", 2L);

        try (ActiveLogFile activeLogFile = new ActiveLogFile(path)) {
            activeLogFile.append(recordA);
            activeLogFile.append(recordB);

            int recordALength = LogRecordSerializer.encode(recordA).length;
            ByteBuffer buffer = activeLogFile.readFrom(0, recordALength);

            assertEquals(recordALength, buffer.remaining());
            assertEquals(Optional.of(recordA), LogRecordSerializer.decode(buffer));
        }
    }

    @Test
    void readFrom_maxLengthBeyondRemaining_isCappedAtActualRemainingBytes(@TempDir Path tempDir) {
        Path path = tempDir.resolve("active.log");
        LogRecord record = LogRecord.of("key", "value", 1L);

        try (ActiveLogFile activeLogFile = new ActiveLogFile(path)) {
            activeLogFile.append(record);

            ByteBuffer buffer = activeLogFile.readFrom(0, Integer.MAX_VALUE);

            assertEquals(LogRecordSerializer.encode(record).length, buffer.remaining());
        }
    }

    private static byte[] concat(byte[] first, byte[] second) {
        byte[] result = new byte[first.length + second.length];
        System.arraycopy(first, 0, result, 0, first.length);
        System.arraycopy(second, 0, result, first.length, second.length);
        return result;
    }
}
