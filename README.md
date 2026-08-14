# barrelkv

[Bitcask](https://riak.com/assets/bitcask-intro.pdf) の原理に基づいたシンプルな Key-Value ストアの実装(個人学習目的)。

追記専用ログファイルへの書き込みと、インメモリの `keydir`(`key -> ログ上の位置`)によって、単純な仕組みながら高速な読み書きとクラッシュリカバリを実現しています。設計の詳細は [CLAUDE.md](./CLAUDE.md) を参照してください。

## 特徴

- 追記専用ログへの Put / Get / Delete(tombstone) / Compaction
- ログファイルのサイズ上限によるローテーション
- 起動時のクラッシュリカバリ(壊れた末尾レコードを検出してスキップ)
- Hint ファイルによる起動時の高速化
- 全キーの列挙(keys())
- `ReentrantReadWriteLock` による並行アクセス対応

## 必要環境

- Java 21
- (同梱の Gradle Wrapper を使うので Gradle 自体のインストールは不要)

## ビルド・テスト

```bash
./gradlew build
```

## 試してみる

### CLI で対話的に使う

```bash
./gradlew run --args="./data 10485760"
```

引数はそれぞれ「データディレクトリ」「ログファイルのローテーションサイズ上限(バイト)」です。省略するとカレントディレクトリの `barrelkv-data`、上限 10MB がデフォルトになります。

```
barrelkv CLI - data dir: /path/to/data
commands: put <key> <value> | get <key> | delete <key> | compact | help | exit
> put hello world
OK
> get hello
world
> delete hello
OK
> get hello
(not found)
> exit
```

#### CLI コマンド一覧

| コマンド | 説明 |
|---|---|
| `put <key> <value>` | `key` に `value` を書き込む(既存キーの場合は上書き) |
| `get <key>` | `key` の値を取得する。存在しない場合は `(not found)` と表示 |
| `delete <key>` | `key` を削除する(tombstone レコードを追記) |
| `compact` | 古いログファイルを整理し、有効な最新エントリのみ書き直す |
| `help` | コマンド一覧を表示する |
| `exit` / `quit` | CLI を終了する |

### 単体で配布する

Gradle が使えない相手にも配布したい場合は、実行スクリプト付きの配布物を作れます。

```bash
./gradlew installDist
./build/install/barrelkv/bin/barrelkv ./data 10485760
```

`build/install/barrelkv/` ごと渡せば、受け取った側は Java 21 さえ入っていればそのまま実行できます(`bin/barrelkv.bat` は Windows 用)。

### ライブラリとして使う

`git clone` してビルドし、`build/classes/java/main` をクラスパスに追加すれば `BarrelKv` クラスを直接利用できます。

```java
import io.github.heruoji.barrelkv.core.BarrelKv;
import java.nio.file.Path;

try (BarrelKv db = new BarrelKv(Path.of("./data"), 10 * 1024 * 1024)) {
    db.put("hello", "world");
    db.get("hello");   // Optional[world]
    db.keys();         // Set["hello"]
    db.delete("hello");
}
```

#### 公開 API 一覧(`core.BarrelKv`)

| メソッド | 説明 |
|---|---|
| `BarrelKv(Path directory, long maxFileSizeBytes)` | `directory` 内のログファイル群から keydir を再構築して起動する。`maxFileSizeBytes` はログローテーションのサイズ上限 |
| `void put(String key, String value)` | `key` に `value` を書き込む(既存キーの場合は上書き) |
| `Optional<String> get(String key)` | `key` の値を取得する。存在しない場合は `Optional.empty()` |
| `void delete(String key)` | `key` を削除する(tombstone レコードを追記) |
| `Set<String> keys()` | 現在保持している全キーを返す(防御的コピー) |
| `void compact()` | 古いログファイルを整理し、有効な最新エントリのみアクティブファイルへ書き直す |
| `void close()` | Hint ファイルを書き出してからクローズする。`try-with-resources` での利用を推奨 |

JShell でその場で試すこともできます。

```bash
./gradlew compileJava -q
jshell --class-path build/classes/java/main
```

## パッケージ構成

| パッケージ | 責務 |
|---|---|
| `record` | レコードのバイナリ ⇔ Java 型のシリアライズ/デシリアライズ |
| `storage` | ログファイル・Hint ファイルへの I/O |
| `index` | keydir(インメモリインデックス)の管理 |
| `core` | Put/Get/Delete/Compaction を提供する公開 API |
| `cli` | 対話的に試すための簡易 REPL |

詳細なアーキテクチャ方針・バイナリフォーマット・実装ステップは [CLAUDE.md](./CLAUDE.md) にまとめています。
