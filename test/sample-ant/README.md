# sample-ant

`jar-sha1-maven-tsv` の動作確認用ミニ Ant プロジェクトです。

## 構成

```text
sample-ant/
├── build.xml
├── lib/
│   ├── commons-io-2.15.1.jar      # Maven Central に存在 → FOUND
│   ├── gson-2.10.jar              # Maven Central に存在 → FOUND
│   ├── jaxen-1.2.0.jar            # Maven Central に存在 → FOUND
│   ├── acme-internal-1.0.jar      # ローカル偽 JAR（override 可）
│   └── legacy/
│       └── should-skip-legacy.jar # exclude_dirs: lib/legacy → スキャン対象外
└── target/
    └── extra/
        └── should-skip-target.jar # exclude_dirs: target → スキャン対象外
```

`dist/exclude_dirs.txt` に `target` と `lib/legacy` がある前提では、検出される JAR は `lib/` 直下の 4 個だけです。

## 実行例

リポジトリルートから:

```bash
mvn -q package
java -jar dist/jar-sha1-maven-tsv-1.0.0.jar test/sample-ant -o out.tsv -v
```
