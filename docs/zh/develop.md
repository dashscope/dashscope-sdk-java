# 开发者指南

## 准备仓库

SDK 开发需要 Maven 和 JDK 8+。SDK 的目标是 Java 8；使用更新的 JDK 构建时仍会校验 Java 8 API。生成完整 Javadoc 时用 JDK 17。

## 格式化与测试

```bash
bash lint.sh              # 对 SDK 和测试源码应用 google-java-format
mvn clean test
mvn install -DskipTests -Dgpg.skip=true -Dmaven.javadoc.skip=true
mvn -f examples/pom.xml clean test
```

全量 SDK 测试包含 Qwen 分词测试。离线环境请在运行 `mvn clean test` 前预置词表，并将 `DASHSCOPE_QWEN_VOCAB` 指向该文件，见[词表解析](guides/tokenization.md)。

示例工程独立构建，先安装同一 checkout 的 SDK 再测试。单个示例的运行命令与干跑边界见[示例中心](examples.md)。

## 预览文档

```bash
python3 -m venv .venv-docs
source .venv-docs/bin/activate
python -m pip install -r requirements-doc.txt
python -m mkdocs build --strict
JDK17=/path/to/jdk17 bash docs/serve.sh  # 预览并生成 Javadoc
```

文档改动同时更新英文和简体中文。参阅[维护指南](https://github.com/dashscope/dashscope-sdk-java/blob/main/docs/README.md)和[两站统一模板](https://github.com/dashscope/dashscope-sdk-java/blob/main/DOCS_TEMPLATE.md)。
