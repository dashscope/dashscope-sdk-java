# 发行说明

逐版本的权威变更记录发布在
[GitHub Releases](https://github.com/dashscope/dashscope-sdk-java/releases)。
文档对应源码版本：**{{ sdk_version }}**。已发布版本见下方列表。

{{ release_notes }}

## 未发布

- 模型压缩（`client.fineTunes().compress()`）：量化模板目录 `templates()` + 压缩任务 `jobs()`
  （create/get/list/cancel/delete/logs/wait），create 默认不重试（无幂等键），offset 分页跨页遍历，
  异步孪生（调度器轮询 wait）。
- Responses API（`client.responses()`）：create/get/delete、`inputItems().list` 游标分页、SSE 流式
  （`ResponsesStream`：text/reasoning 增量、终态全量响应）、typed 工具 builder、session-cache 头、异步孪生。
- Conversations API（`client.conversations()`）：CRUD + items 子资源、metadata 校验、游标分页、异步孪生。
- Anthropic Messages API（`client.messages()`）：create + SSE 客户端聚合（`MessagesStream`/`MessageBuilder`）、
  web_search 计费标识注入、`anthropic-version` 头、异步孪生。
- **行为变更**：`models().list(pageNo, pageSize, provider, options)` 现在改为
  **服务端筛选**（此前仅对当前页做客户端筛选）。`totalCount` 反映筛选后的集合；
  其他页上的匹配项不再被隐藏。
- Models：服务端筛选参数（`ModelsListParams`）、富元数据（价格保持字符串、上下文窗口、
  模态）、翻页遍历、`iter`/`listAll`/`isAvailable`、注入的
  `servedRegion`/`workspace`/`serviceSite`、只读 `limits()`/`permissions()`、
  60 秒目录缓存与 `refresh`。
- Config：地域白名单替换为安全 DNS 标签策略（配置工作空间后未知地域可通过；
  显式 `baseUrl` 绕过端点映射）。
- `RegionRouter`/`AsyncRegionRouter`：显式开启的跨地域模型发现（不路由、无回退）。
- Deployments：id 去空白校验 + 路径中恰好一次百分号编码；PTU 吞吐预留请求
  在发送前被拒绝（延期特性）。
- **源码兼容**：`HttpTransport.executeGet` 新增 `QueryParams` 重载；查询参数位置
  传裸 `null` 字面量的调用现在会产生二义性、无法编译，需显式强转：
  `executeGet(path, (Map<String, String>) null, module, options)`。二进制兼容不受影响。
- **行为变更**：调用方自带的查询 map 若含 null 值（如 `jobs().list(map, …)`），
  现在会跳过这些条目；此前 wire 上会输出不带 `=` 的裸 `key`。
- Batches：`client.batches()` 提供 OpenAI 兼容批量推理——兼容模式文件子资源
  （`files().upload/content/list/get/delete`）、批量任务（`create/get/list/cancel/wait`）、
  本地 `validateInput` 校验、`downloadOutput`/`downloadError` 结果下载。游标分页
  （`CursorPage`/`AsyncCursorPage`）、小写状态、create 默认不重试。
  见 [Batches 与 Batch Chat](guides/batches.md)。
- Batch Chat：`client.batchChat().completions().create(...)`——专用 batch 网关上的
  排队式同步折扣推理；OpenAI 扁平请求体、非流式、默认 3600s 超时（自定义 60..3600s）、
  默认不重试。
- 异步孪生：`DashScopeAsyncClient.batches()/batchChat()`；异步 `wait` 经 daemon
  调度器延时重 poll，不占用工作线程。
- **行为变更**：`HttpTransport` 的 GET/DELETE/form 路径接受绝对 URL，绝对 URL 现在
  绕过解析后的 base URL（兼容模式端点使用）；相对路径行为不变。

## 3.0 亮点

首个 3.0 版本。SDK 围绕类型化、资源式客户端重构；旧版调用可通过迁入 `com.alibaba.dashscope.legacy_2x` 的冻结接口继续使用。AgentStudio 和 `shared` 不属于冻结层。

| 领域 | 新特性 |
|---|---|
| 资源式客户端 | 统一 `DashScopeClient` 入口，挂载 16 个类型化资源（`chat()`、`embeddings()`、`audio()`、`agentStudio()`……），Lombok builder 请求参数与类型化响应。见[特性](features.md)。 |
| 异步客户端 | 受支持的一元调用返回 `CompletableFuture<T>`，流式返回 RxJava `Flowable<T>`。异步语音入口仅支持批量 ASR，不支持双工会话。见[异步客户端](guides/async.md)。 |
| 类文本流式 | `createStreaming` 返回 `ResponseStream<T>`（`Iterable` + `AutoCloseable`），默认增量帧。见[对话与流式](guides/chat.md)。 |
| 类型化错误 | unchecked 的 `DashScopeException` 家族（`AuthenticationException`、`RateLimitException`、`ContentFilterException`、`ApiTimeoutException`……），携带 `code`、HTTP 状态码与 `request_id`。见[错误与诊断](guides/errors.md)。 |
| 自动重试 | 非流式 HTTP 按请求配置和失败类型重试，不判断操作是否幂等。支持退避和 `Retry-After` / `Retry-After-ms` / `X-Should-Retry`；用 `RequestOptions` 逐请求覆盖。见[错误与诊断](guides/errors.md)。 |
| 配置链 | builder > 系统属性 > 环境变量 > `~/.dashscope/config.toml` > 默认值；逐请求 `RequestOptions`。见[配置](guides/configuration.md)。 |
| 加密通道 | 可选 RSA 信封加密（`RequestOptions.enableEncryption(true)`），自动获取并缓存网关公钥。 |
| AgentStudio | 托管智能体资源（agents、sessions、events、记忆库、凭据库……）与 `legacy_2x` 解耦，独立端点（`DASHSCOPE_AGENTSTUDIO_URL`），SSE 流单次遍历语义。见 [AgentStudio](guides/agentstudio.md)。 |
| 本地分词器 | `TokenizerFactory.qwen()` 使用已有词表时可离线计数；缺少词表时可能下载。另有远程 `tokenization().count`。见[分词器](guides/tokenization.md)。 |
| 冻结的 2.x facade | 迁入 `legacy_2x` 的接口已废弃并将在 4.0 移除；AgentStudio 和 `shared` 不受此移除计划影响。见[从 2.x 迁移](migrating.md)。 |
| 工程质量 | JDK 8+ 字节码、ErrorProne 检查和 CI Mock 干跑。麦克风实时识别与要求 HTTPS 下载结果的批量转写不在干跑范围内，归档的旧版示例也不参与构建。见[示例中心](examples.md)。 |

## 2.x 系列

2.x 代际（发布至 **v2.23.8**，2026 年 11 月）围绕按能力划分的入口类构建 ——
`new Generation()`、`new MultiModalConversation()`、`new ImageSynthesis()`……——
搭配受检异常 `ApiException` / `NoApiKeyException` / `InputRequiredException`，以及
`ResultCallback` / `Flowable` 流式调用。

在 3.x 构件继续使用迁入 `com.alibaba.dashscope.legacy_2x` 的 API，需要更改 import 并重新编译。该层已**冻结**、废弃，并将在 4.0 移除。包名映射见[旧版 2.x](legacy.md)，入口对照表见[从 2.x 迁移](migrating.md)。2.x 各版本的变更记录仍可在
[GitHub Releases](https://github.com/dashscope/dashscope-sdk-java/releases) 查阅。
