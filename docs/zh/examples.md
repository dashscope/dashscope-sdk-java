---
description: "从对话和流式到完整应用：按能力选择 Java SDK 示例，区分离线运行和真实调用。"
---
# 示例中心

从可运行的类入手，再到对应指南了解它用了哪些 SDK 接口。`examples/` 是独立的 Maven 工程，建议选用与目标 SDK 版本匹配的 checkout 或 tag。完整类名、输入文件和命令参数见[仓库示例目录](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/README_zh.md)。

## 跑通第一个示例

克隆 [Java SDK 仓库](https://github.com/dashscope/dashscope-sdk-java)，使用 JDK 8+ 和 Maven，在仓库根目录把当前 checkout 的 SDK 安装到本地 Maven 仓库：

```bash
mvn install -DskipTests -Dgpg.skip=true -Dmaven.javadoc.skip=true
```

=== "离线：成功与异常"

    ```bash
    mvn -q -f examples/pom.xml compile exec:java \
      -Dexec.mainClass=com.alibaba.dashscope.examples.engineering.testing.LocalMockDebugging
    ```

    不需要 API Key，不请求云端。观察文本、Token 用量、类型化异常，以及不抛异常时的错误响应。网关只监听回环地址，原理见[本地 Mock 调试](guides/local-mock.md)。

=== "真实服务：对话与流式"

    ```bash
    export DASHSCOPE_API_KEY="<your-api-key>"
    mvn -q -f examples/pom.xml compile exec:java \
      -Dexec.mainClass=com.alibaba.dashscope.examples.atomic.chat.ChatCompletionsCreate
    ```

    先看到完整回答，再看到逐段输出。地域、工作空间和模型按实际接入环境设置，见[配置](guides/configuration.md)。真实调用可能计费。

## 按能力找代码

下表类名省略 `com.alibaba.dashscope.examples.` 前缀。运行时，把上文 `-Dexec.mainClass` 换成完整类名。

| 我想做什么 | 先看哪个类 | 对应指南 |
| --- | --- | --- |
| 对话、流式输出或异步调用 | `atomic.chat.ChatCompletionsCreate`、`atomic.chat.ChatCompletionsCreateAsync` | [对话与流式](guides/chat.md)、[异步客户端](guides/async.md) |
| 对图片提问 | `atomic.multimodal.MultimodalChatCreate` | [多模态](guides/multimodal.md) |
| 检索知识并对候选重排 | `atomic.embeddings.EmbeddingsCreate`、`atomic.rerank.RerankCreate` | [向量化与重排](guides/embeddings-rerank.md) |
| 生成媒体并跟踪任务 | `atomic.images.ImagesGenerate`、`atomic.videos.VideosGenerate` | [图像与视频](guides/images-videos.md) |
| 合成、转写或启动实时会话 | `atomic.audio.*`，按传输方式和音频输入选择 | [语音](guides/audio.md) |
| 上传数据或跟踪微调 | `atomic.files.FilesManage`、`atomic.finetunes.FineTunesCreate` | [文件与微调](guides/files-finetunes.md) |
| 本地或远程统计 Token | `atomic.chat.TokenizationLocalCount`、`atomic.chat.TokenizationCount` | [分词器](guides/tokenization.md) |
| 调用应用或获取结构化决策 | `atomic.apps.AppsCompletionsCreate`、`atomic.decision.DecisionCreate` | [应用源码](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/apps/AppsCompletionsCreate.java)、[决策源码](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/decision/DecisionCreate.java) |
| 运行托管智能体并消费会话事件 | `recipes.agentstudio.AgentStudioQuickStart` | [AgentStudio](guides/agentstudio.md) |
| 运行带 TEE 证明的机密推理（CMaaS）——拦截器、原始协议 JSON、自带 HTTP、本地网关或类型化客户端 | `engineering.cmaas.CmaasInterceptorUsage`、`CmaasProtocolProxyUsage`、`CmaasEngineUsage`、`CmaasGatewayServer`、`CmaasClientUsage` | [CMaaS](guides/cmaas.md) |

## 从一次调用走向完整应用

| 层次 | 学习重点 |
| --- | --- |
| `01_atomic_capabilities` | 一类一个能力，重点看请求 builder、返回类型和输入。 |
| `02_advanced_engineering` | 注入 Mock、缓存结果、用熔断器切换地域，或用 `engineering.batches.AsyncBatchWait` 并发轮询两个任务。 |
| `03_agent_recipes` | 将调用组合成工具循环、RAG 或 AgentStudio 工作流。`recipes.responses.ResponsesToolLoop` 展示入参验证和轮次上限。 |
| `04_real_world_scenarios` | RAG、会议和分诊默认在本地演示。`scenarios.triage.BatchTicketTriageHarness` 展示如何续跑批任务并合并部分结果。 |

上述三个批任务和 Responses 示例默认离线运行；准确命令和在线运行参数见上方的仓库目录。

安装同一 checkout 的 SDK 后，可执行 `mvn -f examples/pom.xml clean test` 运行离线干跑。套件用 Mock 端点，不需要云端密钥；依赖麦克风硬件的示例及强制 HTTPS 下载结果的批量转写示例不在干跑内。Maven 首次解析构建依赖仍可能联网。

会创建云端资源的示例请使用测试工作空间；部分语音示例需要输入文件或麦克风。[旧版示例](https://github.com/dashscope/dashscope-sdk-java/tree/main/examples/legacy_2x)不参与当前示例工程构建，复用时参阅[迁移指南](migrating.md)。
