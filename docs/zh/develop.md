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

## 类型粒度约定

`types.*` 数据类的文件粒度遵循以下规则（v3.1 起的新模块适用）：

- 仅被单一宿主使用的从属数据类（usage 明细、内容块、错误体等）嵌套为宿主的 `public static` 类，如 `ResponseUsage.InputTokensDetails`、`StoredResponse.Error`、`ConversationItem.ContentPart`。
- 被多个 service 或包消费的类型保留独立顶层文件，如 `CursorListParams`；参数类一律配嵌套 `Builder`。
- 无参数的标记工具归入容器类集中声明，如 `ResponseTools.WebSearchTool`。
- 已发布类型冻结：v3.0.0 已发布的类型（如 `types.models.Model`、`types.models.ModelList`）保持顶层形式，不回改嵌套，避免破坏既有用户的 import 路径；v3.1 新增的类型即使位于这些包内也按上述嵌套规则执行。两种粒度并存是有意的发布边界，不是遗漏。

## 预览文档

```bash
python3 -m venv .venv-docs
source .venv-docs/bin/activate
python -m pip install -r requirements-doc.txt
python -m mkdocs build --strict
JDK17=/path/to/jdk17 bash docs/serve.sh  # 预览并生成 Javadoc
```

文档改动同时更新英文和简体中文。参阅[维护指南](https://github.com/dashscope/dashscope-sdk-java/blob/main/docs/README.md)和[两站统一模板](https://github.com/dashscope/dashscope-sdk-java/blob/main/DOCS_TEMPLATE.md)。
