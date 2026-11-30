# 发布说明

逐版本的权威变更记录发布在
[GitHub Releases](https://github.com/dashscope/dashscope-sdk-java/releases)。
当前 SDK 版本：**{{ sdk_version }}**。

{{ release_notes }}

## {{ sdk_version }} —— 3.0 新代际

首个 3.0 版本。SDK 围绕单一的类型化、资源式客户端重构；完整的 2.x API 以冻结形式保留在
`com.alibaba.dashscope.legacy_2x` 下。

| 领域 | 新特性 |
|---|---|
| 资源式客户端 | 统一 `DashScopeClient` 入口，挂载 16 个类型化资源（`chat()`、`embeddings()`、`audio()`、`agentStudio()`……），Lombok builder 请求参数与类型化响应。见[特性](features.md)。 |
| 异步镜像 | `DashScopeAsyncClient` 完整镜像同步表面：一元调用返回 `CompletableFuture<T>`，流式返回 RxJava `Flowable<T>`，运行在客户端持有的守护线程池上。见[异步客户端](guides/async.md)。 |
| 类文本流式 | `createStreaming` 返回 `ResponseStream<T>`（`Iterable` + `AutoCloseable`），默认增量帧。见[对话与流式](guides/chat.md)。 |
| 类型化错误 | unchecked 的 `DashScopeException` 家族（`AuthenticationException`、`RateLimitException`、`ContentFilterException`、`ApiTimeoutException`……），携带 `code`、HTTP 状态码与 `request_id`。见[错误与诊断](guides/errors.md)。 |
| 自动重试 | 幂等传输失败按指数退避 + 抖动重试；遵循 `Retry-After` / `Retry-After-ms` / `X-Should-Retry`；`RequestOptions` 支持逐请求覆盖。 |
| 配置链 | builder > 系统属性 > 环境变量 > `~/.dashscope/config.toml` > 默认值；逐请求 `RequestOptions`。见[配置](guides/configuration.md)。 |
| 加密通道 | 可选 RSA 信封加密（`RequestOptions.enableEncryption(true)`），自动获取并缓存网关公钥。 |
| AgentStudio | 托管智能体资源（agents、sessions、events、记忆库、凭据库……）与 `legacy_2x` 解耦，独立端点（`DASHSCOPE_AGENTSTUDIO_URL`），SSE 流单次遍历语义。见 [AgentStudio](guides/agentstudio.md)。 |
| 本地分词器 | 离线 Qwen BPE token 计数（`TokenizerFactory.qwen()`），词表带缓存；另有远程 `tokenization().count`。见[分词器](guides/tokenization.md)。 |
| 冻结的 2.x facade | 全部 2.x 类迁至 `com.alibaba.dashscope.legacy_2x.*`，已废弃并将在 4.0 移除。见[从 2.x 迁移](migrating.md)。 |
| 工程质量 | JDK 8+ 字节码、ErrorProne 零静默错误门禁、离线示例套件 —— `examples/` 中每个示例都在 CI 里对 mock 网关运行。 |

## 2.x 系列

2.x 代际（发布至 **v2.23.8**，2026 年 11 月）围绕按能力划分的入口类构建 ——
`new Generation()`、`new MultiModalConversation()`、`new ImageSynthesis()`……——
搭配受检异常 `ApiException` / `NoApiKeyException` / `InputRequiredException`，以及
`ResultCallback` / `Flowable` 流式调用。

完整的 2.x API 在 3.0 构件中以 `com.alibaba.dashscope.legacy_2x` 包的形式保留，
既有代码更新 import 后即可继续编译。它已**冻结**：新能力只落在 3.0 客户端上，
facade 已废弃并将在 4.0 移除。包名映射见[旧版 2.x](legacy.md)，入口对照表见
[从 2.x 迁移](migrating.md)。2.x 各版本的变更记录仍可在
[GitHub Releases](https://github.com/dashscope/dashscope-sdk-java/releases) 查阅。