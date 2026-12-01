# Maven Version Browser

`groupId:artifactId` を入れると、Maven Central のバージョン一覧（同一メジャー最新 / 全体最新）を表示する小さな Web UI です。

HTML + JS のフロントと、**ブラウザ CORS 回避用のローカルプロキシ**（JDK のみ）で動きます。`index.html` をダブルクリックで開いただけでは API に届かない点に注意してください。

## 起動

```powershell
cd version-browser
.\run.ps1
```

または:

```powershell
cd version-browser
javac ProxyServer.java
java ProxyServer 8765
```

ブラウザで [http://127.0.0.1:8765/](http://127.0.0.1:8765/) を開きます。

## 使い方

1. 入力欄に `gson`（artifactId）や `com.google.code.gson`（groupId）、または `g:a` を入力
2. 候補が出たら選択（↑↓ / Enter でも可）。確定すると一覧取得
3. テーブルで version / DATE PUBLISHED などを確認（列ヘッダクリックでソート）
4. 必要なら「プレリリースも表示」をオン

候補 API: `GET /api/suggest?q=...`

## 構成

| ファイル | 役割 |
|----------|------|
| `index.html` / `styles.css` / `app.js` | UI |
| `ProxyServer.java` | 静的配信 + `/api/versions` で Maven Central 取得 |
| `run.ps1` | コンパイル＆起動 |

## API

`GET /api/versions?g={groupId}&a={artifactId}`

`maven-metadata.xml` のバージョン一覧と、各版の **DATE PUBLISHED**（Solr GAV の `timestamp`。未収録の新版は JAR `Last-Modified`）を JSON で返します。UI の表にも `DATE PUBLISHED` 列を表示します。
