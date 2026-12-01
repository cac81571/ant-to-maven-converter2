# jar-sha1-maven-tsv

Ant プロジェクト配下の JAR を再帰スキャンし、SHA-1 を Maven Central と照合して TSV を出力する CLI です。

## 機能

- `.jar` を再帰収集し SHA-1 を計算
- `search.maven.org` で SHA-1 **完全一致**のみ照合（名前検索なし）
- ヒット時に `groupId` / `artifactId` / `version` / リリース日（Solr `timestamp`）を取得
- `maven-metadata.xml` から **同一メジャーの最新安定版**を選定（alpha / beta / rc / SNAPSHOT 等を除外）
- `~/.jar-sha1-maven-tsv/cache/` に結果をキャッシュ（2 回目以降を高速化）

## 必要環境

- Java 17 以上
- Maven 3.x（ビルド用）

## ビルド

```bash
mvn clean package
```

実行可能 JAR: `target/jar-sha1-maven-tsv-1.0.0.jar`

## 実行

```bash
java -jar target/jar-sha1-maven-tsv-1.0.0.jar <projectDir> [-o out.tsv] [--no-cache] [-v]
java -jar target/jar-sha1-maven-tsv-1.0.0.jar --dump-cache [-o out.tsv]
```

### サンプルプロジェクト

`test/sample-ant` に JAR 数個入りのミニ Ant プロジェクトがあります。

```bash
java -jar target/jar-sha1-maven-tsv-1.0.0.jar test/sample-ant -o out.tsv -v
```

| 引数 | 説明 |
|------|------|
| `projectDir` | スキャン対象ディレクトリ |
| `-o FILE` | TSV 出力先（省略時は標準出力） |
| `--no-cache` | キャッシュを使わない |
| `--dump-cache` | キャッシュだけから TSV を出力（スキャンなし） |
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

## キャッシュ

`~/.jar-sha1-maven-tsv/cache/cache.tsv` は出力 TSV に近い列構成ですが、`jarDirPath` は保存せず末尾に `ts` を付けます。

```text
jarName	sha1	sha1Hit	groupId	artifactId	version	releaseDate	majorLatestVersion	majorLatestReleaseDate	allLatestVersion	allLatestReleaseDate	status	ts
```

| 内容 | TTL |
|------|-----|
| `FOUND` の GAV（`groupId`〜`releaseDate`） | 無期限 |
| `majorLatest*` / `allLatest*` | 7 日（期限切れ時のみ再取得） |
| `NOT_FOUND` | 30 日 |

ウォームキャッシュがあれば API なしで再スキャン結果を再現できます。キャッシュだけ見たい場合は `--dump-cache` を使います。
