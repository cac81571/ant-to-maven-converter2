# sample-ant

`jar-sha1-maven-tsv` の動作確認用ミニ Ant プロジェクトです。

## 構成

```text
sample-ant/
├── build.xml
└── lib/
    ├── commons-io-2.15.1.jar   # Maven Central に存在 → FOUND
    ├── gson-2.10.jar           # Maven Central に存在 → FOUND
    ├── jaxen-1.2.0.jar         # Maven Central に存在 → FOUND
    └── acme-internal-1.0.jar   # ローカル偽 JAR → NOT_FOUND
```

## 実行例

リポジトリルートから:

```bash
mvn -q package
java -jar target/jar-sha1-maven-tsv-1.0.0.jar test/sample-ant -o out.tsv -v
```
