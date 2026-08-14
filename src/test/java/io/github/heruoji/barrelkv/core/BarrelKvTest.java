package io.github.heruoji.barrelkv.core;

import io.github.heruoji.barrelkv.record.LogRecord;
import io.github.heruoji.barrelkv.record.LogRecordSerializer;
import io.github.heruoji.barrelkv.storage.ActiveLogFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BarrelKvTest {

    private static final String FIRST_FILE_NAME = "0000000000000000001.log";
    private static final String SECOND_FILE_NAME = "0000000000000000002.log";
    private static final String THIRD_FILE_NAME = "0000000000000000003.log";
    private static final String FOURTH_FILE_NAME = "0000000000000000004.log";

    @Test
    void put_thenGet_sameInstance_returnsValue(@TempDir Path tempDir) {
        try (BarrelKv db = new BarrelKv(tempDir, Long.MAX_VALUE)) {
            db.put("key", "value");
            assertEquals(Optional.of("value"), db.get("key"));
        }
    }

    @Test
    void put_sameKeyTwice_getReturnsLatestValue(@TempDir Path tempDir) {
        try (BarrelKv db = new BarrelKv(tempDir, Long.MAX_VALUE)) {
            db.put("key", "first");
            db.put("key", "second");
            assertEquals(Optional.of("second"), db.get("key"));
        }
    }

    @Test
    void get_recordNotAtEndOfFile_stillReturnsCorrectValue(@TempDir Path tempDir) {
        try (BarrelKv db = new BarrelKv(tempDir, Long.MAX_VALUE)) {
            db.put("key1", "value1");
            db.put("key2", "value2");
            db.put("key3", "value3");

            assertEquals(Optional.of("value1"), db.get("key1"));
            assertEquals(Optional.of("value2"), db.get("key2"));
        }
    }

    @Test
    void get_onNeverPutKey_returnsEmpty(@TempDir Path tempDir) {
        try (BarrelKv db = new BarrelKv(tempDir, Long.MAX_VALUE)) {
            assertEquals(Optional.empty(), db.get("missing"));
        }
    }

    @Test
    void keys_onEmptyDb_returnsEmptySet(@TempDir Path tempDir) {
        try (BarrelKv db = new BarrelKv(tempDir, Long.MAX_VALUE)) {
            assertEquals(Set.of(), db.keys());
        }
    }

    @Test
    void keys_afterPuts_returnsAllPutKeys(@TempDir Path tempDir) {
        try (BarrelKv db = new BarrelKv(tempDir, Long.MAX_VALUE)) {
            db.put("a", "1");
            db.put("b", "2");
            assertEquals(Set.of("a", "b"), db.keys());
        }
    }

    @Test
    void keys_afterDelete_excludesDeletedKey(@TempDir Path tempDir) {
        try (BarrelKv db = new BarrelKv(tempDir, Long.MAX_VALUE)) {
            db.put("a", "1");
            db.put("b", "2");
            db.delete("a");
            assertEquals(Set.of("b"), db.keys());
        }
    }

    @Test
    void keys_afterRestart_reflectsRebuiltKeydir(@TempDir Path tempDir) {
        try (BarrelKv first = new BarrelKv(tempDir, Long.MAX_VALUE)) {
            first.put("a", "1");
            first.put("b", "2");
            first.delete("a");
        }
        try (BarrelKv second = new BarrelKv(tempDir, Long.MAX_VALUE)) {
            assertEquals(Set.of("b"), second.keys());
        }
    }

    @Test
    void reopeningSamePath_rebuildsKeydirFromLog_getReturnsValuesWithoutNewPuts(@TempDir Path tempDir) {
        try (BarrelKv first = new BarrelKv(tempDir, Long.MAX_VALUE)) {
            first.put("key1", "value1");
            first.put("key2", "value2");
        }

        try (BarrelKv second = new BarrelKv(tempDir, Long.MAX_VALUE)) {
            assertEquals(Optional.of("value1"), second.get("key1"));
            assertEquals(Optional.of("value2"), second.get("key2"));
        }
    }

    @Test
    void delete_afterPut_getReturnsEmpty(@TempDir Path tempDir) {
        try (BarrelKv db = new BarrelKv(tempDir, Long.MAX_VALUE)) {
            db.put("key", "value");
            db.delete("key");

            assertEquals(Optional.empty(), db.get("key"));
        }
    }

    @Test
    void delete_onNeverPutKey_doesNotThrowAndGetStaysEmpty(@TempDir Path tempDir) {
        try (BarrelKv db = new BarrelKv(tempDir, Long.MAX_VALUE)) {
            assertDoesNotThrow(() -> db.delete("missing"));
            assertEquals(Optional.empty(), db.get("missing"));
        }
    }

    @Test
    void delete_thenPutAgain_getReturnsNewValue(@TempDir Path tempDir) {
        try (BarrelKv db = new BarrelKv(tempDir, Long.MAX_VALUE)) {
            db.put("key", "first");
            db.delete("key");
            db.put("key", "second");

            assertEquals(Optional.of("second"), db.get("key"));
        }
    }

    @Test
    void delete_persistsAcrossRestart_getReturnsEmptyAfterReopen(@TempDir Path tempDir) {
        try (BarrelKv first = new BarrelKv(tempDir, Long.MAX_VALUE)) {
            first.put("key", "value");
            first.delete("key");
        }

        try (BarrelKv second = new BarrelKv(tempDir, Long.MAX_VALUE)) {
            assertEquals(Optional.empty(), second.get("key"));
        }
    }

    @Test
    void rotation_getOnKeyInOlderRotatedAwayFile_stillWorks(@TempDir Path tempDir) {
        int recordLength = LogRecordSerializer.encode(LogRecord.of("key1", "value1", 0L)).length;

        try (BarrelKv db = new BarrelKv(tempDir, recordLength)) {
            db.put("key1", "value1"); // ちょうど閾値に達し、この場でローテーションが起きる
            db.put("key2", "value2"); // 新しいファイルに入る

            assertTrue(Files.exists(tempDir.resolve(SECOND_FILE_NAME)));
            assertEquals(Optional.of("value1"), db.get("key1"));
            assertEquals(Optional.of("value2"), db.get("key2"));
        }
    }

    @Test
    void rotation_recordCrossingThreshold_causesNextAppendToLandInNewFile(@TempDir Path tempDir) {
        int recordLength = LogRecordSerializer.encode(LogRecord.of("key1", "value", 0L)).length;

        try (BarrelKv db = new BarrelKv(tempDir, recordLength + 1)) {
            db.put("key1", "value"); // recordLength < 閾値、まだファイル1のまま
            assertTrue(Files.exists(tempDir.resolve(FIRST_FILE_NAME)));
            assertTrue(Files.notExists(tempDir.resolve(SECOND_FILE_NAME)));

            db.put("key2", "value"); // 累積2*recordLength >= 閾値、ここでローテーション
            assertTrue(Files.exists(tempDir.resolve(SECOND_FILE_NAME)));

            db.put("key3", "value"); // ファイル2に入る
            assertEquals(Optional.of("value"), db.get("key3"));
        }
    }

    @Test
    void restart_multipleRotations_allKeysStillGettableAfterRebuild(@TempDir Path tempDir) {
        int recordLength = LogRecordSerializer.encode(LogRecord.of("key0", "value0", 0L)).length;

        try (BarrelKv first = new BarrelKv(tempDir, recordLength)) {
            for (int i = 0; i < 5; i++) {
                first.put("key" + i, "value" + i);
            }
        }

        assertTrue(Files.exists(tempDir.resolve(SECOND_FILE_NAME)));

        try (BarrelKv second = new BarrelKv(tempDir, recordLength)) {
            for (int i = 0; i < 5; i++) {
                assertEquals(Optional.of("value" + i), second.get("key" + i));
            }
        }
    }

    @Test
    void restart_lastWriteWinsAcrossFiles_earlierFileValueSurvivesIfKeyUntouchedLater(@TempDir Path tempDir) {
        int recordLength = LogRecordSerializer.encode(LogRecord.of("a", "1", 0L)).length;

        try (BarrelKv first = new BarrelKv(tempDir, recordLength)) {
            first.put("a", "1"); // ファイル1、この場でローテーション
            first.put("b", "2"); // ファイル2。"a"はこれ以降触れない
        }

        try (BarrelKv second = new BarrelKv(tempDir, recordLength)) {
            assertEquals(Optional.of("1"), second.get("a"));
            assertEquals(Optional.of("2"), second.get("b"));
        }
    }

    @Test
    void restart_tombstoneInEarlierFile_keyNeverTouchedAgain_getReturnsEmptyAfterRebuild(@TempDir Path tempDir) {
        int putLength = LogRecordSerializer.encode(LogRecord.of("a", "1", 0L)).length;
        int tombstoneLength = LogRecordSerializer.encode(LogRecord.tombstone("a", 0L)).length;
        long threshold = putLength + tombstoneLength;

        try (BarrelKv first = new BarrelKv(tempDir, threshold)) {
            first.put("a", "1"); // ファイル1(putLength < threshold、まだローテーションしない)
            first.delete("a"); // 累積putLength+tombstoneLength >= threshold、ここでローテーション
            first.put("b", "2"); // ファイル2
        }

        try (BarrelKv second = new BarrelKv(tempDir, threshold)) {
            assertEquals(Optional.empty(), second.get("a"));
            assertEquals(Optional.of("2"), second.get("b"));
        }
    }

    @Test
    void reopen_resumesNumberingFromHighestExistingFileId_furtherRotationContinuesSequence(@TempDir Path tempDir) {
        int recordLength = LogRecordSerializer.encode(LogRecord.of("k1", "v1", 0L)).length;

        try (BarrelKv first = new BarrelKv(tempDir, recordLength)) {
            first.put("k1", "v1"); // ファイル1、ローテーションでファイル2作成
        }
        assertTrue(Files.exists(tempDir.resolve(SECOND_FILE_NAME)));

        try (BarrelKv second = new BarrelKv(tempDir, recordLength)) {
            second.put("k2", "v2"); // ファイル2、ローテーションでファイル3作成
        }

        assertTrue(Files.exists(tempDir.resolve("0000000000000000003.log")));
    }

    @Test
    void rebuild_tombstoneAfterPut_getReturnsEmpty(@TempDir Path tempDir) {
        Path path = tempDir.resolve(FIRST_FILE_NAME);

        try (ActiveLogFile raw = new ActiveLogFile(path)) {
            raw.append(LogRecord.of("key", "value", 1L));
            raw.append(LogRecord.tombstone("key", 2L));
        }

        try (BarrelKv db = new BarrelKv(tempDir, Long.MAX_VALUE)) {
            assertEquals(Optional.empty(), db.get("key"));
        }
    }

    @Test
    void rebuild_stopsCleanlyAtTruncatedTail_validRecordsBeforeItAreStillGettable(@TempDir Path tempDir)
            throws IOException {
        Path path = tempDir.resolve(FIRST_FILE_NAME);

        try (ActiveLogFile raw = new ActiveLogFile(path)) {
            raw.append(LogRecord.of("key", "value", 1L));
        }
        Files.write(path, new byte[] {1, 2, 3}, StandardOpenOption.APPEND);

        try (BarrelKv db = assertDoesNotThrow(() -> new BarrelKv(tempDir, Long.MAX_VALUE))) {
            assertEquals(Optional.of("value"), db.get("key"));
        }
    }

    @Test
    void rebuild_corruptedTailInNonLastFile_recordsInLaterFilesStillLoadCorrectly(@TempDir Path tempDir)
            throws IOException {
        Path firstPath = tempDir.resolve(FIRST_FILE_NAME);
        Path secondPath = tempDir.resolve(SECOND_FILE_NAME);

        try (ActiveLogFile raw = new ActiveLogFile(firstPath)) {
            raw.append(LogRecord.of("a", "1", 1L));
        }
        Files.write(firstPath, new byte[] {1, 2, 3}, StandardOpenOption.APPEND);

        try (ActiveLogFile raw = new ActiveLogFile(secondPath)) {
            raw.append(LogRecord.of("b", "2", 2L));
        }

        try (BarrelKv db = assertDoesNotThrow(() -> new BarrelKv(tempDir, Long.MAX_VALUE))) {
            assertEquals(Optional.of("1"), db.get("a"));
            assertEquals(Optional.of("2"), db.get("b"));
        }
    }

    @Test
    void compact_onlyActiveFileExists_isNoOp(@TempDir Path tempDir) {
        try (BarrelKv db = new BarrelKv(tempDir, Long.MAX_VALUE)) {
            db.put("key1", "value1");
            db.put("key2", "value2");

            db.compact();

            assertTrue(Files.exists(tempDir.resolve(FIRST_FILE_NAME)));
            assertTrue(Files.notExists(tempDir.resolve(SECOND_FILE_NAME)));
            assertEquals(Optional.of("value1"), db.get("key1"));
            assertEquals(Optional.of("value2"), db.get("key2"));
        }
    }

    @Test
    void compact_liveKeyInOldFile_rescuedAndOldFileDeleted_bothKeysGettable(@TempDir Path tempDir) {
        int recordLength = LogRecordSerializer.encode(LogRecord.of("a", "1", 0L)).length;

        try (BarrelKv db = new BarrelKv(tempDir, recordLength)) {
            db.put("a", "1"); // file1、ちょうど閾値に達しファイル2へローテーション
            db.put("b", "2"); // file2(active)。"a"はこれ以降触れない

            assertTrue(Files.exists(tempDir.resolve(FIRST_FILE_NAME)));

            db.compact();

            assertTrue(Files.notExists(tempDir.resolve(FIRST_FILE_NAME)));
            assertEquals(Optional.of("1"), db.get("a"));
            assertEquals(Optional.of("2"), db.get("b"));
        }
    }

    @Test
    void compact_tombstoneAndItsOriginalPutBothInOldFiles_keyStaysGoneAfterCompactAndRestart(@TempDir Path tempDir) {
        int putLength = LogRecordSerializer.encode(LogRecord.of("a", "1", 0L)).length;
        int tombstoneLength = LogRecordSerializer.encode(LogRecord.tombstone("a", 0L)).length;
        long threshold = tombstoneLength;

        try (BarrelKv db = new BarrelKv(tempDir, threshold)) {
            db.put("a", "1"); // file1 -> ローテーションでfile2
            db.delete("a"); // file2 -> ローテーションでfile3
            db.put("b", "2"); // file3(active)

            assertTrue(Files.exists(tempDir.resolve(FIRST_FILE_NAME)));
            assertTrue(Files.exists(tempDir.resolve(SECOND_FILE_NAME)));

            db.compact();

            assertTrue(Files.notExists(tempDir.resolve(FIRST_FILE_NAME)));
            assertTrue(Files.notExists(tempDir.resolve(SECOND_FILE_NAME)));
            assertEquals(Optional.empty(), db.get("a"));
        }

        try (BarrelKv reopened = new BarrelKv(tempDir, Long.MAX_VALUE)) {
            assertEquals(Optional.empty(), reopened.get("a"));
            assertEquals(Optional.of("2"), reopened.get("b"));
        }
    }

    @Test
    void compact_rescuedKeyNewLocation_survivesRestart(@TempDir Path tempDir) {
        int recordLength = LogRecordSerializer.encode(LogRecord.of("a", "1", 0L)).length;

        try (BarrelKv db = new BarrelKv(tempDir, recordLength)) {
            db.put("a", "1"); // file1 -> ローテーションでfile2
            db.put("b", "2"); // file2(active)。"a"はこれ以降触れない

            db.compact(); // "a"をfile2へレスキューし、file1を削除
        }

        try (BarrelKv reopened = new BarrelKv(tempDir, Long.MAX_VALUE)) {
            assertEquals(Optional.of("1"), reopened.get("a"));
            assertEquals(Optional.of("2"), reopened.get("b"));
        }
    }

    @Test
    void compact_repeatedOverwritesOfSameKey_reducesFileCountAndKeepsLatestValue(@TempDir Path tempDir) {
        int recordLength = LogRecordSerializer.encode(LogRecord.of("k", "0", 0L)).length;

        try (BarrelKv db = new BarrelKv(tempDir, recordLength)) {
            for (int i = 0; i <= 3; i++) {
                db.put("k", String.valueOf(i)); // 毎回ちょうど閾値に達し、即座にローテーション
            }
            assertTrue(Files.exists(tempDir.resolve(FOURTH_FILE_NAME)));

            db.compact();

            assertTrue(Files.notExists(tempDir.resolve(FIRST_FILE_NAME)));
            assertTrue(Files.notExists(tempDir.resolve(SECOND_FILE_NAME)));
            assertTrue(Files.notExists(tempDir.resolve(THIRD_FILE_NAME)));
            assertTrue(Files.notExists(tempDir.resolve(FOURTH_FILE_NAME)));
            assertEquals(Optional.of("3"), db.get("k"));
        }
    }

    @Test
    void compact_rescueDuringCompactionTriggersFurtherRotation_allKeysStillGettable(@TempDir Path tempDir) {
        int recordLength = LogRecordSerializer.encode(LogRecord.of("a", "1", 0L)).length;
        long threshold = 2L * recordLength;

        try (BarrelKv db = new BarrelKv(tempDir, threshold)) {
            db.put("a", "1"); // file1, size=recordLength (< threshold)
            db.put("b", "2"); // file1, size=2*recordLength (>= threshold) -> ローテーションでfile2
            db.put("c", "3"); // file2(active), size=recordLength (< threshold)。"a"/"b"はこれ以降触れない

            assertTrue(Files.exists(tempDir.resolve(FIRST_FILE_NAME)));

            db.compact();
            // "a"のレスキューでfile2がちょうど閾値に達し、compaction中にfile3へローテーションする。
            // "b"はそのfile3へレスキューされる。

            assertTrue(Files.notExists(tempDir.resolve(FIRST_FILE_NAME)));
            assertTrue(Files.exists(tempDir.resolve(THIRD_FILE_NAME)));
            assertEquals(Optional.of("1"), db.get("a"));
            assertEquals(Optional.of("2"), db.get("b"));
            assertEquals(Optional.of("3"), db.get("c"));
        }
    }

    @Test
    void compact_calledAgainWithNothingLeftToCompact_secondCallIsNoOp(@TempDir Path tempDir) {
        int recordLength = LogRecordSerializer.encode(LogRecord.of("a", "1", 0L)).length;

        try (BarrelKv db = new BarrelKv(tempDir, recordLength + 1)) {
            db.put("a", "1"); // file1, size=recordLength (< threshold)
            db.put("a", "2"); // file1, size=2*recordLength (>= threshold) -> ローテーションでfile2(空)

            db.compact();
            // "a"(最新値"2")のみレスキュー。レスキュー後のfile2サイズはrecordLength(< threshold)なので
            // compaction自体はさらなるローテーションを起こさない。これでfile1が削除され、
            // アクティブなfile2だけが残る。

            assertTrue(Files.notExists(tempDir.resolve(FIRST_FILE_NAME)));
            assertEquals(Optional.of("2"), db.get("a"));

            assertDoesNotThrow(db::compact); // 古いファイルが存在しないので即リターンする
            assertEquals(Optional.of("2"), db.get("a"));
        }
    }

    @Test
    void close_writesHintFilesForNonActiveIdsOnly(@TempDir Path tempDir) {
        int recordLength = LogRecordSerializer.encode(LogRecord.of("key", "value", 0L)).length;

        try (BarrelKv db = new BarrelKv(tempDir, recordLength)) {
            db.put("a", "1"); // file1, size=recordLength (< threshold)
            db.put("b", "2"); // file1が閾値に達し、file2(active)へローテーション
        }

        assertTrue(Files.exists(tempDir.resolve("0000000000000000001.hint")));
        assertTrue(Files.notExists(tempDir.resolve("0000000000000000002.hint")));
    }

    @Test
    void close_neverWritesHintForActiveFile_evenWhenItHasContent(@TempDir Path tempDir) {
        try (BarrelKv db = new BarrelKv(tempDir, Long.MAX_VALUE)) {
            db.put("key", "value"); // 唯一のファイル、常にアクティブ
        }

        assertTrue(Files.notExists(tempDir.resolve(FIRST_FILE_NAME.replace(".log", ".hint"))));
    }

    @Test
    void rebuild_usesHintNotFullScan_deadRecordCorruptionInSameFileDoesNotAffectLiveKey(@TempDir Path tempDir)
            throws IOException {
        int recordLength = LogRecordSerializer.encode(LogRecord.of("a", "old", 0L)).length; // "new"も同じ3文字
        long threshold = 2L * recordLength;

        try (BarrelKv db = new BarrelKv(tempDir, threshold)) {
            db.put("a", "old"); // file1, size=recordLength (< threshold)
            db.put("a", "new"); // file1, size=2*recordLength (>= threshold) -> ローテーションでfile2(active)
        } // close(): file1のヒントに "a" -> (file1, offset=recordLength, ts) が書かれる

        // file1内の1回目(死んでいる)レコードのバイト列だけを破壊する。2回目(生きている)の
        // レコード(offset=recordLength以降)には触れない。
        Path firstDataFile = tempDir.resolve(FIRST_FILE_NAME);
        byte[] bytes = Files.readAllBytes(firstDataFile);
        bytes[5] ^= 0x01;
        Files.write(firstDataFile, bytes);

        try (BarrelKv reopened = new BarrelKv(tempDir, Long.MAX_VALUE)) {
            // フルスキャンだったら1回目の壊れたレコードでこのファイルの走査が止まり、"a"はkeydirに
            // 載らないはず。ヒントを使っていれば、file1を先頭から読まずに直接offset=recordLengthを
            // 指すので、この破損の影響を受けない。
            assertEquals(Optional.of("new"), reopened.get("a"));
        }
    }

    @Test
    void reopen_missingHintForSealedFile_fallsBackToFullScan(@TempDir Path tempDir) throws IOException {
        int recordLength = LogRecordSerializer.encode(LogRecord.of("key1", "value1", 0L)).length;

        try (BarrelKv db = new BarrelKv(tempDir, recordLength)) {
            db.put("key1", "value1"); // file1 -> ローテーション
            db.put("key2", "value2"); // さらにローテーション
        }

        Files.deleteIfExists(tempDir.resolve("0000000000000000001.hint")); // 前回不整合終了を想定

        try (BarrelKv reopened = new BarrelKv(tempDir, Long.MAX_VALUE)) {
            assertEquals(Optional.of("value1"), reopened.get("key1"));
            assertEquals(Optional.of("value2"), reopened.get("key2"));
        }
    }

    @Test
    void reopen_corruptedHintForSealedFileWithValidData_fallsBackToFullScan(@TempDir Path tempDir)
            throws IOException {
        int recordLength = LogRecordSerializer.encode(LogRecord.of("key1", "value1", 0L)).length;

        try (BarrelKv db = new BarrelKv(tempDir, recordLength)) {
            db.put("key1", "value1"); // file1 -> ローテーション
            db.put("key2", "value2"); // さらにローテーション
        }

        Path hintPath = tempDir.resolve("0000000000000000001.hint");
        byte[] hintBytes = Files.readAllBytes(hintPath);
        hintBytes[hintBytes.length - 1] ^= 0x01; // file1本体は無傷、ヒントのみ破損させる
        Files.write(hintPath, hintBytes);

        try (BarrelKv reopened = new BarrelKv(tempDir, Long.MAX_VALUE)) {
            assertEquals(Optional.of("value1"), reopened.get("key1"));
            assertEquals(Optional.of("value2"), reopened.get("key2"));
        }
    }

    @Test
    void compactionRescuedKey_thenLaterSealed_hintCorrectlyCoversIt_afterRestart(@TempDir Path tempDir) {
        int recordLength = LogRecordSerializer.encode(LogRecord.of("a", "1", 0L)).length;
        long threshold = 2L * recordLength;

        try (BarrelKv db = new BarrelKv(tempDir, threshold)) {
            db.put("a", "1"); // file1
            db.put("b", "2"); // file1がちょうど閾値に達し、file2(active)へローテーション

            db.compact(); // "a","b"をfile2へレスキュー。file1は削除される。
            // レスキュー中にfile2自体も閾値に達し、file3(active)へローテーションする。

            db.put("c", "3"); // 現在のアクティブファイルへ
        } // close(): 封鎖されたfile2(compactionで生成)のヒントが書かれる

        try (BarrelKv reopened = new BarrelKv(tempDir, Long.MAX_VALUE)) {
            assertEquals(Optional.of("1"), reopened.get("a"));
            assertEquals(Optional.of("2"), reopened.get("b"));
            assertEquals(Optional.of("3"), reopened.get("c"));
        }
    }

    @Test
    void secondClose_regeneratesHint_removedKeyNotResurrectedOnThirdOpen(@TempDir Path tempDir) {
        int recordLength = LogRecordSerializer.encode(LogRecord.of("a", "1", 0L)).length;

        try (BarrelKv first = new BarrelKv(tempDir, recordLength)) {
            first.put("a", "1"); // file1、ちょうど閾値に達しfile2(active)へローテーション
        } // close(): file1のヒントに"a"が記録される

        try (BarrelKv second = new BarrelKv(tempDir, Long.MAX_VALUE)) {
            assertEquals(Optional.of("1"), second.get("a")); // ヒント経由で復元されていることの前提確認
            second.delete("a"); // file2(active)にtombstoneが書かれる
        } // close(): file1のヒントが"a"なしで再生成される(空リストで上書き)

        try (BarrelKv third = new BarrelKv(tempDir, Long.MAX_VALUE)) {
            assertEquals(Optional.empty(), third.get("a")); // 古い(第1回close時点の)ヒント内容が復活しない
        }
    }
}
