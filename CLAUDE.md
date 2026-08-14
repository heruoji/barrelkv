# barrelkv

Bitcaskの原理に基づいたシンプルなKey-Valueストアの実装(個人学習目的)。

## 技術スタック
- Java 21
- Gradle 9.7.0 (Kotlin DSL)
- JUnit5
- groupId: io.github.heruoji

## アーキテクチャ方針
- 追記専用ログファイル(active file)にレコードを書き込む
- keydir: `key -> (file_id, value_size, value_pos, timestamp)` を保持するインメモリのHashMap
  - 現時点の実装(`index.Keydir`/`index.KeydirEntry`)では、`value_pos`は「valueバイト自体の位置」ではなく**レコード先頭のバイトオフセット**として保持する(`storage.ActiveLogFile.append()`が返す値そのまま)。Getはそのオフセットから`LogRecordSerializer.decode()`でレコード1件分をまるごと読み直し、`value`を取り出す。storage/core層がヘッダサイズやUTF-8バイト長を意識せずに済むための簡略化(誤解を避けるため、コード上のフィールド名は`recordOffset`としている)
    - ただし「まるごと読み直す」際にファイル末尾まで読むと`get()`のコストがファイルサイズに比例してしまう。これを避けるため、`LogRecordSerializer.HEADER_SIZE`(固定20バイト)と`peekRecordLength(ByteBuffer)`(ヘッダだけからレコード全体の正確なバイト長を求める、CRC等は見ない軽量ヘルパー)を公開し、`get()`は「(1)ヘッダ分だけ読む→(2)正確な長さを判定→(3)その長さだけ読み直す」という2段階の`ActiveLogFile.readFrom(offset, maxLength)`呼び出しで、常にそのレコード分だけを読むようにしている
  - `value_size`はまだkeydirエントリに含めていない。keydirは起動時にログ全体をスキャンして作り直す設計であり永続化しないため、後から追加しても移行コストが無い。compaction/hintファイル(Step6/7)で実際に必要になった時点で追加する
  - `file_id`はStep5(ログローテーション)で`KeydirEntry`に追加済み。ログファイルは`storage.LogFileSet`がディレクトリ単位で管理し、`%019d.log`(19桁ゼロパディングの連番、`Long.MAX_VALUE`の桁数に合わせているため文字列ソート=数値ソートになる)というファイル名がそのまま`file_id`になる。`core.BarrelKv`のコンストラクタは単一ファイルパスではなく「ログファイル群を置くディレクトリのパス」と「ローテーションのサイズ上限(バイト数)」を受け取る
- 削除はtombstoneレコードとして追記する(物理削除はcompaction時にのみ行う)
- ログファイルは一定サイズでローテーションし、新しいactive fileに切り替える
- compaction/merge: 古いログファイル群を走査し、有効な最新エントリのみ新しいファイルに書き出す
  - 実装(`core.BarrelKv.compact()`)は、keydirを「真実の源」としてそのまま使う。古いファイル群を独自に再スキャンして「キーごとの最新」を判定するロジックは書かず、keydirの各エントリが指す`fileId`が現在のアクティブファイル以外(=古いファイル)であるものだけを、通常の`put`と同じ`LogFileSet.append()`経路で書き直す。専用のマージ出力ファイル管理は作らない
  - 書き直すレコードのタイムスタンプは元の`KeydirEntry`のものを保持する(compactionは物理的な移動であり新しい書き込みではないため)
  - この設計により、compaction中にクラッシュしても安全: 古いファイルの元エントリと書き直し先(より大きいfileId)の両方が残るだけで、再起動時の`rebuildKeydir()`が既存の「fileIdが大きい方が勝つ」ロジックのままで正しく解決する
- hintファイル: 起動時のkeydir再構築を高速化するための補助インデックス
  - 生成タイミング: `core.BarrelKv.close()`時に、その時点のkeydirの内容だけを使って、非アクティブな全ファイル分を一括(上書き)生成する。put/delete/compactの内部にはフックしない。close()を呼ばずにクラッシュした場合、そのセッションで新たに封鎖されたファイルにHintが無いだけで正しさには影響しない
  - 信頼モデル: all-or-nothing。1件でも壊れていたら(存在しない/IOException/デコード失敗/末尾に読み切れないバイトが残る、いずれか)、そのHintファイル全体を信頼せず対応するデータファイルの既存フルスキャンにフォールバックする。現在アクティブなファイルのHintは絶対に読みにいかない(まだ書き込み中で末尾が正当に壊れている可能性があるため)
  - Hintは`value`を持たず、tombstoneに相当する概念も無い(あるキーがどのHintにも登場しないこと自体が「もう存在しない」ことの完全な証拠になる。削除・上書きは必ずより新しい(fileIdが大きい)ファイルで発生し、`rebuildKeydir()`は昇順に処理してmapを上書き/削除するため)

## レコードのバイナリフォーマット
[crc: 4bytes(int)][timestamp: 8bytes(long)][key_size: 4bytes(int)][value_size: 4bytes(int)][key: UTF-8 bytes][value: UTF-8 bytes]
- **長さプレフィックス方式**を採用する(区切り文字は使わない。keyやvalueに任意のバイト列が含まれても安全にパースするため)
- **エンディアン**: Big Endian(Javaの `ByteBuffer` / `DataOutputStream` のデフォルトに従う)
- **文字列エンコーディング**: UTF-8で明示的に統一する
- **tombstone(削除)**: `value_size = -1` で表現し、valueバイト列自体は書き込まない(空文字列valueとの区別のため)
- **crcの計算対象**: `timestamp` 以降〜`value` までの全バイト列(`java.util.zip.CRC32` を使用)
- **読み込み時の検証**: CRCが不一致、または末尾でレコードが読み切れない場合は「壊れたレコード」とみなし、そこでログの読み込みを打ち切る(クラッシュリカバリの安全性を担保するため)
  - 実装上は、この「壊れたレコード」の検出を**例外ではなく`Optional<LogRecord>`の`empty()`で表現する**(`decode()`は例外を投げない)。クラッシュリカバリ時に必ず発生しうる正常な制御フローであり、例外的な異常ではないため。`BarrelKvException`は真に予期しない異常(将来のI/O例外など)専用に予約する

## 責務の分離(想定パッケージ構成)
- `io.github.heruoji.barrelkv.record` : レコードのシリアライズ/デシリアライズ(バイナリ ⇔ Java型の変換)
  - レコードのJava表現は`LogRecord`という名前のクラス(Java言語の`record`型)とする。`java.lang.Record`との名前衝突を避けるため`Record`という名前は使わない
  - `key`/`value`は公開API上は`String`として扱う(UTF-8バイト列への変換は`record`パッケージ内に閉じ込め、他層に漏らさない)。tombstoneは`value == null`で表現し、`value_size = -1`はワイヤーフォーマットのみの概念とする(Javaオブジェクト側にはサイズを持たせない)
  - `timestamp`は呼び出し側(`core`層)が生成して渡す。`record`パッケージ内で`System.currentTimeMillis()`等を呼ばない(純粋な変換ロジックとして保つため)
- `io.github.heruoji.barrelkv.storage` : ログファイルへの読み書き(I/O)
- `io.github.heruoji.barrelkv.index` : keydir(インメモリインデックス)の管理
- `io.github.heruoji.barrelkv.core` : Put/Get/Delete/Compactionを提供する公開API(`keys()`で全キー列挙も可能。`Keydir.keys()`の薄いラッパー)

## コーディング規約
- 例外は独自の非チェック例外クラスにラップする(例: `BarrelKvException`)。ただし、壊れたレコードの検出のようにクラッシュリカバリ時に必ず発生しうる想定内の制御フローには例外を使わず、戻り値(`Optional`等)で表現する。例外は真に予期しない異常(I/O異常など)に限定する
- シリアライズ/デシリアライズの責務は、他の層(storage, index)に漏れ出さないようにする

## テスト方針
- 各機能ごとにJUnit5でテストを書く
- 特に以下を重視する:
    - クラッシュリカバリ(ログ末尾が途中で終わっている/CRC不一致のレコードを正しくスキップできるか)
    - tombstone後にGetした際、正しく「存在しない」として扱われるか
    - Compaction前後でデータの整合性が保たれるか
- Put/Get/Delete/Compactionそれぞれについて正常系・異常系を用意する

## 実装の進め方(ステップ)
1. レコードのシリアライズ/デシリアライズ(バイナリフォーマットの実装)
2. 追記専用ログへのPut
3. 起動時にログ全体を読んでkeydirを構築 + Getの実装
4. Delete(tombstone書き込み + keydirから除去)
5. ログファイルのサイズ制限とローテーション(active fileの切り替え)
6. Compaction/Merge処理
7. Hintファイルによる起動時のkeydir再構築の高速化
8. (余力があれば)並行アクセス対応
   - `core.BarrelKv`に`ReentrantReadWriteLock`を1つ持たせ、`get()`は読み取りロック(共有)、`put()`/`delete()`/`compact()`/`close()`は書き込みロック(排他)を取る。`Keydir`/`LogFileSet`自体は変更しない(非スレッドセーフな`HashMap`/`TreeMap`のままでよい) — この排他制御により、読み取り中は書き込みが起きず、書き込み中は他の誰も動けない状態が保証されるため、内部コレクションへの同時アクセスは構造的に発生しない
   - 書き込みを読み取りに対しても排他にしている理由: (1)内部コレクションが非スレッドセーフなため、(2)`compact()`が古いファイルを物理削除するため、読み取り中のファイルが削除されると読み取り側が失敗しうる