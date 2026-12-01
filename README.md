# jar-sha1-maven-tsv

Ant プロジェクト配下の JAR を再帰スキャンし、SHA-1 を Maven Central と照合して TSV を出力する CLI です。

## 機能

- `.jar` を再帰収集し SHA-1 を計算
- `search.maven.org` で SHA-1 **完全一致**のみ照合（名前検索なし）
- ヒット時に `groupId` / `artifactId` / `version` / リリース日（Solr `timestamp`）を取得
- `maven-metadata.xml` から **同一メジャーの最新安定版**を選定（alpha / beta / rc / SNAPSHOT 等を除外）
- 実行 JAR と同じフォルダにキャッシュ（`cache_jar.tsv` / `cache_version.tsv`。IDE 実行時は `~/.jar-sha1-maven-tsv/cache/`）
- 社内 JAR / SHA-1 未検出 JAR は `override_jar.tsv`（キー `jarName`）で GAV を手登録可能
- JAR ファイル名リストから GAV TSV を出力（`--jarlist2tsv`）

## 必要環境

- Java 17 以上
- Maven 3.x（ビルド用）

## ビルド

```bash
mvn clean package
```

実行可能 JAR: `dist/ant-to-mvn.jar`（`mvn package` で `target/` からコピー。`mvn clean` しても `dist/` の設定・キャッシュは残ります）

## 実行

```bash
java -jar dist/ant-to-mvn.jar --ant2tsv <projectDir> [-o out.tsv] [--no-cache] [-v]
java -jar dist/ant-to-mvn.jar --ant2tsv --dump-cache [-o out.tsv]
java -jar dist/ant-to-mvn.jar --jarlist2tsv <listFile> [-o out.tsv] [--no-cache] [-v]
```

| モード | 説明 |
|--------|------|
| `--ant2tsv` | Ant プロジェクトの JAR をスキャン（SHA-1）し Maven GAV の TSV を出力 |
| `--jarlist2tsv` | JAR ファイル名リストから Maven GAV の TSV を出力 |

`--jarlist2tsv` の解決順: `override_jar` → `cache_jar`（jarName）→ ファイル名から `artifactId-version` を推定して Solr 検索。`sha1` は空・`sha1Hit=MISS`。

### サンプル

```bash
java -jar dist/ant-to-mvn.jar --ant2tsv test/sample-ant -o out.tsv -v
java -jar dist/ant-to-mvn.jar --jarlist2tsv test/sample-jarlist.txt -o out-list.tsv -v
```

| 引数 | 説明 |
|------|------|
| `projectDir` | スキャン対象ディレクトリ（`--ant2tsv`） |
| `listFile` | 1行1 jar 名のテキスト（`--jarlist2tsv`） |
| `-o FILE` | TSV 出力先（省略時は標準出力） |
| `--no-cache` | キャッシュを使わない |
| `--dump-cache` | キャッシュだけから TSV を出力（`--ant2tsv` 時） |
| `-v` | 進捗を標準エラーへ出力 |

### TSV 列

`jarName` / `jarDirPath` / `sha1` / `sha1Hit` / `groupId` / `artifactId` / `version` / `releaseDate` / `majorLatestVersion` / `majorLatestReleaseDate` / `allLatestVersion` / `allLatestReleaseDate` / `status`

| 列 | 意味 |
|----|------|
| `sha1Hit` | Maven Central の SHA-1 照合結果（`HIT` / `MISS`） |
| `majorLatestVersion` / `majorLatestReleaseDate` | 同一メジャー内の最新安定版とそのリリース日 |
| `allLatestVersion` / `allLatestReleaseDate` | メジャー跨ぎを含む最新安定版とそのリリース日 |
| `status` | `FOUND` / `NOT_FOUND` / `ERROR` |

`jarDirPath` はスキャンルートからの相対ディレクトリです。

## 関連: バージョン一覧ブラウザ

`version-browser/` に、`groupId:artifactId` を入力して Maven Central のバージョン一覧を見る HTML+JS アプリがあります（ローカルプロキシ付き）。詳細は [version-browser/README.md](version-browser/README.md)。

## キャッシュ / 設定

実行 JAR と同じフォルダに置きます（TTL なし。IDE 実行時は `~/.jar-sha1-maven-tsv/cache/`）。

| ファイル | 種別 | キー | 主な列 |
|----------|------|------|--------|
| `cache_jar.tsv` | 自動 | `sha1` | `sha1Hit` / `jarName` / GAV / `releaseDate` / `status` |
| `cache_version.tsv` | 自動 | `groupId` + `artifactId` | `major` / `majorLatest*` / `allLatest*` |
| `override_jar.tsv` | 手編集 | `jarName` | `groupId` / `artifactId` / `version` / `releaseDate` |
| `pin_version.csv` | 手編集 | `groupId` + `artifactId` | `major` / `adoptedVersion` / `adoptedReleaseDate` |
| `exclude_dirs.txt` | 手編集 | （1行1フォルダ） | スキャン除外ディレクトリ |

### override_jar.tsv

SHA-1 未検出（または `cache_jar` が `NOT_FOUND`）のとき、ファイル名完全一致で GAV を補完します。ヒット時は `status=FOUND`・`sha1Hit=MISS`。この行は `cache_jar` に書きません。

```text
jarName	groupId	artifactId	version	releaseDate
acme-internal-1.0.jar	com.acme	acme-internal	1.0	
```

### pin_version.csv

カンマ区切り。`major` を指定すると、照合できた JAR のバージョンから導出したメジャーより **こちらを優先** して `majorLatest*` を決めます。`adoptedVersion` / `adoptedReleaseDate`（採用バージョン）は今後利用予定で、現状は読み込むだけです。

```text
groupId,artifactId,major,adoptedVersion,adoptedReleaseDate
jaxen,jaxen,2,,
```

### exclude_dirs.txt

JAR 探索時にスキップするフォルダを1行ずつ書きます（`#` でコメント可）。

- 単一名（例: `target` / `.git`）… パス上のどの階層でもその名前のディレクトリを除外
- 相対パス（例: `lib/legacy`）… スキャンルートからの相対パス接頭辞で除外

```text
# VCS / build
.git
target
# project-specific
lib/legacy
```

ウォームキャッシュがあれば API なしで再スキャン結果を再現できます。キャッシュだけ見たい場合は `--dump-cache` を使います。
