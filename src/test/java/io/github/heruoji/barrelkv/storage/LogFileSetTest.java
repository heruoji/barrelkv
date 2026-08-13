package io.github.heruoji.barrelkv.storage;

import io.github.heruoji.barrelkv.exception.BarrelKvException;
import io.github.heruoji.barrelkv.record.HintEntry;
import io.github.heruoji.barrelkv.record.LogRecord;
import io.github.heruoji.barrelkv.record.LogRecordSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LogFileSetTest {

    private static final String FIRST_FILE_NAME = "0000000000000000001.log";
    private static final String SECOND_FILE_NAME = "0000000000000000002.log";
    private static final String THIRD_FILE_NAME = "0000000000000000003.log";
    private static final String FOURTH_FILE_NAME = "0000000000000000004.log";

    @Test
    void constructor_emptyDirectory_createsFirstFileWithLowestId(@TempDir Path tempDir) {
        try (LogFileSet logFileSet = new LogFileSet(tempDir, Long.MAX_VALUE)) {
            assertTrue(Files.exists(tempDir.resolve(FIRST_FILE_NAME)));
            assertEquals(List.of(1L), logFileSet.fileIds());
        }
    }

    @Test
    void constructor_directoryDoesNotExist_createsItAndFirstFile(@TempDir Path tempDir) {
        Path dbDir = tempDir.resolve("db");

        try (LogFileSet logFileSet = new LogFileSet(dbDir, Long.MAX_VALUE)) {
            assertTrue(Files.isDirectory(dbDir));
            assertTrue(Files.exists(dbDir.resolve(FIRST_FILE_NAME)));
        }
    }

    @Test
    void constructor_pathIsExistingRegularFile_throwsBarrelKvException(@TempDir Path tempDir) throws Exception {
        Path filePath = tempDir.resolve("not-a-directory");
        Files.createFile(filePath);

        assertThrows(BarrelKvException.class, () -> new LogFileSet(filePath, Long.MAX_VALUE));
    }

    @Test
    void append_firstRecord_returnsFileIdOneAndOffsetZero(@TempDir Path tempDir) {
        try (LogFileSet logFileSet = new LogFileSet(tempDir, Long.MAX_VALUE)) {
            AppendResult result = logFileSet.append(LogRecord.of("key", "value", 1L));

            assertEquals(1L, result.fileId());
            assertEquals(0L, result.offset());
        }
    }

    @Test
    void append_multipleRecordsUnderThreshold_allLandInSameFileId(@TempDir Path tempDir) {
        try (LogFileSet logFileSet = new LogFileSet(tempDir, Long.MAX_VALUE)) {
            logFileSet.append(LogRecord.of("key1", "value1", 1L));
            logFileSet.append(LogRecord.of("key2", "value2", 2L));
            logFileSet.append(LogRecord.of("key3", "value3", 3L));

            assertEquals(List.of(1L), logFileSet.fileIds());
        }
    }

    @Test
    void append_recordThatExactlyReachesThreshold_rotatesEagerlyBeforeNextAppend(@TempDir Path tempDir) {
        int recordLength = LogRecordSerializer.encode(LogRecord.of("key", "value", 0L)).length;

        try (LogFileSet logFileSet = new LogFileSet(tempDir, recordLength)) {
            logFileSet.append(LogRecord.of("key", "value", 0L));

            assertTrue(Files.exists(tempDir.resolve(SECOND_FILE_NAME)));
            assertEquals(List.of(1L, 2L), logFileSet.fileIds());

            AppendResult second = logFileSet.append(LogRecord.of("key2", "value", 0L));
            assertEquals(2L, second.fileId());
        }
    }

    @Test
    void append_recordBelowThreshold_doesNotRotateUntilCumulativeSizeReachesThreshold(@TempDir Path tempDir) {
        int recordLength = LogRecordSerializer.encode(LogRecord.of("key1", "value", 0L)).length;

        try (LogFileSet logFileSet = new LogFileSet(tempDir, recordLength + 1)) {
            AppendResult first = logFileSet.append(LogRecord.of("key1", "value", 0L));
            assertEquals(1L, first.fileId());
            assertEquals(List.of(1L), logFileSet.fileIds());

            AppendResult second = logFileSet.append(LogRecord.of("key2", "value", 0L));
            assertEquals(1L, second.fileId());
            assertEquals(List.of(1L, 2L), logFileSet.fileIds());

            AppendResult third = logFileSet.append(LogRecord.of("key3", "value", 0L));
            assertEquals(2L, third.fileId());
        }
    }

    @Test
    void readFrom_recordInActiveFile_returnsDecodableBytes(@TempDir Path tempDir) {
        try (LogFileSet logFileSet = new LogFileSet(tempDir, Long.MAX_VALUE)) {
            LogRecord record = LogRecord.of("key", "value", 1L);
            AppendResult result = logFileSet.append(record);

            ByteBuffer buffer = logFileSet.readFrom(result.fileId(), result.offset(),
                    LogRecordSerializer.encode(record).length);
            assertEquals(Optional.of(record), LogRecordSerializer.decode(buffer));
        }
    }

    @Test
    void readFrom_recordInOlderRotatedAwayFile_returnsDecodableBytes(@TempDir Path tempDir) {
        int recordLength = LogRecordSerializer.encode(LogRecord.of("key", "value", 1L)).length;

        try (LogFileSet logFileSet = new LogFileSet(tempDir, recordLength)) {
            LogRecord recordA = LogRecord.of("key", "value", 1L);
            AppendResult resultA = logFileSet.append(recordA); // ここでローテーション発生
            LogRecord recordB = LogRecord.of("key2", "value", 2L);
            AppendResult resultB = logFileSet.append(recordB);

            assertEquals(1L, resultA.fileId());
            assertEquals(2L, resultB.fileId());

            ByteBuffer bufferA = logFileSet.readFrom(resultA.fileId(), resultA.offset(), recordLength);
            assertEquals(Optional.of(recordA), LogRecordSerializer.decode(bufferA));

            ByteBuffer bufferB = logFileSet.readFrom(resultB.fileId(), resultB.offset(),
                    LogRecordSerializer.encode(recordB).length);
            assertEquals(Optional.of(recordB), LogRecordSerializer.decode(bufferB));
        }
    }

    @Test
    void readFrom_unknownFileId_throwsBarrelKvException(@TempDir Path tempDir) {
        try (LogFileSet logFileSet = new LogFileSet(tempDir, Long.MAX_VALUE)) {
            assertThrows(BarrelKvException.class, () -> logFileSet.readFrom(999L, 0, 10));
        }
    }

    @Test
    void fileIds_afterMultipleRotations_returnsAscendingSortedIds(@TempDir Path tempDir) {
        int recordLength = LogRecordSerializer.encode(LogRecord.of("key", "value", 0L)).length;

        try (LogFileSet logFileSet = new LogFileSet(tempDir, recordLength)) {
            logFileSet.append(LogRecord.of("key", "value", 0L));
            logFileSet.append(LogRecord.of("key", "value", 0L));
            logFileSet.append(LogRecord.of("key", "value", 0L));

            assertEquals(List.of(1L, 2L, 3L, 4L), logFileSet.fileIds());
        }
    }

    @Test
    void constructor_reopeningDirectoryWithExistingFiles_resumesActiveAtHighestIdWithoutCreatingNewFile(
            @TempDir Path tempDir) {
        try (ActiveLogFile file1 = new ActiveLogFile(tempDir.resolve(FIRST_FILE_NAME))) {
            file1.append(LogRecord.of("a", "1", 1L));
        }
        try (ActiveLogFile file2 = new ActiveLogFile(tempDir.resolve(SECOND_FILE_NAME))) {
            file2.append(LogRecord.of("b", "2", 2L));
        }
        try (ActiveLogFile file3 = new ActiveLogFile(tempDir.resolve(THIRD_FILE_NAME))) {
            file3.append(LogRecord.of("c", "3", 3L));
        }

        try (LogFileSet logFileSet = new LogFileSet(tempDir, Long.MAX_VALUE)) {
            assertEquals(List.of(1L, 2L, 3L), logFileSet.fileIds());
            assertTrue(Files.notExists(tempDir.resolve(FOURTH_FILE_NAME)));

            AppendResult result = logFileSet.append(LogRecord.of("d", "4", 4L));
            assertEquals(3L, result.fileId());
            assertTrue(result.offset() > 0L); // ファイル3の既存内容の後ろに続けて書かれる
        }
    }

    @Test
    void constructor_reopeningDirectory_thenRotationContinuesNumberingFromHighestExistingId(@TempDir Path tempDir) {
        int recordLength = LogRecordSerializer.encode(LogRecord.of("key", "value", 0L)).length;

        try (LogFileSet first = new LogFileSet(tempDir, recordLength)) {
            first.append(LogRecord.of("key", "value", 0L));
            first.append(LogRecord.of("key", "value", 0L));
        }
        assertTrue(Files.exists(tempDir.resolve(THIRD_FILE_NAME)));

        try (LogFileSet second = new LogFileSet(tempDir, recordLength)) {
            second.append(LogRecord.of("key", "value", 0L));
            assertTrue(Files.exists(tempDir.resolve(FOURTH_FILE_NAME)));
        }
    }

    @Test
    void close_closesActiveAndAllRotatedAwayFiles(@TempDir Path tempDir) {
        int recordLength = LogRecordSerializer.encode(LogRecord.of("key", "value", 0L)).length;
        LogFileSet logFileSet = new LogFileSet(tempDir, recordLength);
        logFileSet.append(LogRecord.of("key", "value", 0L)); // file1に書いてfile2へローテーション

        logFileSet.close();

        assertThrows(BarrelKvException.class, () -> logFileSet.append(LogRecord.of("key", "value", 0L)));
        assertThrows(BarrelKvException.class, () -> logFileSet.readFrom(1L, 0, 10));
    }

    @Test
    void close_calledTwice_doesNotThrow(@TempDir Path tempDir) {
        LogFileSet logFileSet = new LogFileSet(tempDir, Long.MAX_VALUE);

        logFileSet.close();
        assertDoesNotThrow(logFileSet::close);
    }

    @Test
    void currentFileId_initially_returnsOne(@TempDir Path tempDir) {
        try (LogFileSet logFileSet = new LogFileSet(tempDir, Long.MAX_VALUE)) {
            assertEquals(1L, logFileSet.currentFileId());
        }
    }

    @Test
    void currentFileId_afterRotations_returnsLatestActiveId(@TempDir Path tempDir) {
        int recordLength = LogRecordSerializer.encode(LogRecord.of("key", "value", 0L)).length;

        try (LogFileSet logFileSet = new LogFileSet(tempDir, recordLength)) {
            logFileSet.append(LogRecord.of("key", "value", 0L));
            assertEquals(2L, logFileSet.currentFileId());

            logFileSet.append(LogRecord.of("key", "value", 0L));
            assertEquals(3L, logFileSet.currentFileId());
        }
    }

    @Test
    void deleteFiles_removesFromDiskAndFileIds(@TempDir Path tempDir) {
        int recordLength = LogRecordSerializer.encode(LogRecord.of("key", "value", 0L)).length;

        try (LogFileSet logFileSet = new LogFileSet(tempDir, recordLength)) {
            logFileSet.append(LogRecord.of("key", "value", 0L)); // file1 -> file2
            logFileSet.append(LogRecord.of("key", "value", 0L)); // file2 -> file3

            logFileSet.deleteFiles(List.of(1L, 2L));

            assertTrue(Files.notExists(tempDir.resolve(FIRST_FILE_NAME)));
            assertTrue(Files.notExists(tempDir.resolve(SECOND_FILE_NAME)));
            assertEquals(List.of(3L), logFileSet.fileIds());
        }
    }

    @Test
    void deleteFiles_deletedFileIdNoLongerReadable_throwsBarrelKvException(@TempDir Path tempDir) {
        int recordLength = LogRecordSerializer.encode(LogRecord.of("key", "value", 0L)).length;

        try (LogFileSet logFileSet = new LogFileSet(tempDir, recordLength)) {
            logFileSet.append(LogRecord.of("key", "value", 0L)); // file1 -> file2

            logFileSet.deleteFiles(List.of(1L));

            assertThrows(BarrelKvException.class, () -> logFileSet.readFrom(1L, 0, 10));
        }
    }

    @Test
    void deleteFiles_emptyCollection_isNoOp(@TempDir Path tempDir) {
        try (LogFileSet logFileSet = new LogFileSet(tempDir, Long.MAX_VALUE)) {
            assertDoesNotThrow(() -> logFileSet.deleteFiles(List.of()));
            assertEquals(List.of(1L), logFileSet.fileIds());
        }
    }

    @Test
    void deleteFiles_includesCurrentActiveFileId_throwsAndDeletesNothingInBatch(@TempDir Path tempDir) {
        int recordLength = LogRecordSerializer.encode(LogRecord.of("key", "value", 0L)).length;

        try (LogFileSet logFileSet = new LogFileSet(tempDir, recordLength)) {
            logFileSet.append(LogRecord.of("key", "value", 0L)); // file1 -> file2(active)

            // 無効なid(現在のアクティブファイル)をあえて最後に置く。逐次削除方式だったらfile1は
            // 先に消えてしまっているはず。事前に全件バリデーションすることを検証する。
            assertThrows(BarrelKvException.class, () -> logFileSet.deleteFiles(List.of(1L, 2L)));

            assertTrue(Files.exists(tempDir.resolve(FIRST_FILE_NAME)));
            assertEquals(List.of(1L, 2L), logFileSet.fileIds());
        }
    }

    @Test
    void deleteFiles_includesUnknownFileId_throwsAndDeletesNothingInBatch(@TempDir Path tempDir) {
        int recordLength = LogRecordSerializer.encode(LogRecord.of("key", "value", 0L)).length;

        try (LogFileSet logFileSet = new LogFileSet(tempDir, recordLength)) {
            logFileSet.append(LogRecord.of("key", "value", 0L)); // file1 -> file2

            assertThrows(BarrelKvException.class, () -> logFileSet.deleteFiles(List.of(1L, 999L)));

            assertTrue(Files.exists(tempDir.resolve(FIRST_FILE_NAME)));
            assertEquals(List.of(1L, 2L), logFileSet.fileIds());
        }
    }

    @Test
    void hintPathFor_returnsExpectedHintFileName(@TempDir Path tempDir) {
        try (LogFileSet logFileSet = new LogFileSet(tempDir, Long.MAX_VALUE)) {
            assertEquals(tempDir.resolve("0000000000000000001.hint"), logFileSet.hintPathFor(1L));
        }
    }

    @Test
    void deleteFiles_alsoDeletesExistingHintFile(@TempDir Path tempDir) {
        int recordLength = LogRecordSerializer.encode(LogRecord.of("key", "value", 0L)).length;

        try (LogFileSet logFileSet = new LogFileSet(tempDir, recordLength)) {
            logFileSet.append(LogRecord.of("key", "value", 0L)); // file1 -> file2
            HintFileIO.write(logFileSet.hintPathFor(1L), List.of(new HintEntry("key", 0L, 0L)));
            assertTrue(Files.exists(logFileSet.hintPathFor(1L)));

            logFileSet.deleteFiles(List.of(1L));

            assertTrue(Files.notExists(logFileSet.hintPathFor(1L)));
        }
    }

    @Test
    void deleteFiles_idWithNoHintFile_stillSucceeds(@TempDir Path tempDir) {
        int recordLength = LogRecordSerializer.encode(LogRecord.of("key", "value", 0L)).length;

        try (LogFileSet logFileSet = new LogFileSet(tempDir, recordLength)) {
            logFileSet.append(LogRecord.of("key", "value", 0L)); // file1 -> file2, ヒントファイルは一度も書いていない

            assertDoesNotThrow(() -> logFileSet.deleteFiles(List.of(1L)));
            assertTrue(Files.notExists(tempDir.resolve(FIRST_FILE_NAME)));
        }
    }
}
