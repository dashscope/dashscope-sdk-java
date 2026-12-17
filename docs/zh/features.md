---
description: "Java SDK 特性总览：资源入口、调用方式、协议、配置、调试与兼容策略。"
---
# 特性

DashScope Java SDK 是阿里云百炼的类型化、资源式客户端。主要 HTTP 资源复用 `DashScopeClient` 的 OkHttp 连接池；通过请求 builder 构造参数，通过类型化响应读取结果。

## 资源一览 { #resource-map }

| 能力 | 客户端入口 | 指南 |
| --- | --- | --- |
| 对话与工具调用 | `client.chat()` | [对话与流式](guides/chat.md) |
| 多模态理解 | `client.multimodal()` | [多模态](guides/multimodal.md) |
| 向量化与重排 | `client.embeddings()`、`client.rerank()` | [向量化与重排](guides/embeddings-rerank.md) |
| 图像与视频生成 | `client.images()`、`client.videos()` | [图像与视频](guides/images-videos.md) |
| 语音与会议 | `client.audio()`、`client.tingwu()` | [语音](guides/audio.md) |
| 文件、模型与微调 | `client.files()`、`client.models()`、`client.fineTunes()`、`client.deployments()` | [文件与微调](guides/files-finetunes.md) |
| 批量推理与 Batch Chat | `client.batches()`、`client.batchChat()` | [Batches 与 Batch Chat](guides/batches.md) |
| 托管智能体与 Workflow | `client.agentStudio()` | [AgentStudio](guides/agentstudio.md) |
| Token 计数 | `client.tokenization()` | [分词器](guides/tokenization.md) |
| 应用与决策 | `client.apps()`、`client.decision()` | [客户端资源](reference/resources.md) |

查最小调用写法见[能力速查示例](guides/recipes.md)；找源码与运行命令见[示例中心](examples.md)。

## 同步与异步 { #sync-async }

- `DashScopeClient` 用于同步调用；`DashScopeAsyncClient` 的一元接口返回 `CompletableFuture<T>`，流式接口返回 RxJava `Flowable<T>`。用 `try-with-resources` 管理生命周期。
- 异步 `audio()` 仅支持批量 ASR，双工 WebSocket 会话使用同步客户端。语音模块仍在开发，升级时请留意接口变化。

见[异步客户端](guides/async.md)。

## 流式输出 { #streaming }

对话流式响应通过 SSE 返回增量。同步 `createStreaming()` 返回可迭代、可关闭的 `ResponseStream<T>`，逐块读取 delta；提前退出时也应关闭流。断流后不会自动续传。

见[对话与流式](guides/chat.md)。

## 协议与传输 { #protocols }

- **对话：** `chat().completions()` 使用百炼原生 API，普通请求走 HTTP/JSON、流式响应走 SSE。Java 没有可切换为 OpenAI 或 Anthropic 兼容对话协议的 `protocol` 选项。见[协议与传输](reference/protocols.md)。
- **双工语音：** 合成、识别和实时会话中需要双向传输的接口使用 WebSocket；按任务选择 [HTTP 或 WebSocket 语音接口](guides/audio.md)。

## 配置与请求选项 { #configuration }

客户端配置按「builder 显式参数 → JVM 系统属性 → 环境变量 → `~/.dashscope/config.toml` → 默认值」解析，API Key 还可回退到本地密钥文件。`ClientOptions` 可设置端点、地域、工作空间、超时、重试、自定义 OkHttp client 和 executor；`RequestOptions` 可逐请求覆盖超时、重试、凭据及额外请求头。

见[配置指南](guides/configuration.md)。

## 错误与诊断 { #errors }

失败默认抛出类型化 `DashScopeException`，可读取错误码、HTTP 状态和请求 ID。非流式 HTTP 调用按策略重试可重试的失败。排查鉴权、限流或网络问题时，把请求 ID 和错误码一起记录。

见[错误与诊断](guides/errors.md)。

## 本地开发 { #local-development }

- **Mock 调试：** 将 `baseUrl` 指向回环地址的 Mock 网关，离线演练成功与失败，无需真实 API Key。见[本地 Mock 调试](guides/local-mock.md)。也可用示例工程的 Maven dry-run 套件验证支持离线运行的用例。
- **分词：** `client.tokenization().count()` 请求服务端计数；`TokenizerFactory.qwen()` 用已有词表在本地估算 Token 预算。首次没有可用词表时可能下载。见[分词器](guides/tokenization.md)。

## SDK 专属能力 { #sdk-specific }

- **请求信封加密：** 在 `RequestOptions` 中为单次 HTTP 请求启用 `enableEncryption(true)`。SDK 自动获取并缓存网关公钥。见[加密通道](guides/configuration.md)。
- **机密推理（CMaaS）：** 四种共享同一校验流程的接入方式——OkHttp 拦截器 `CmaasInterceptor`、原始协议 JSON 代理 `CmaasProtocolProxy`、自带 HTTP 传输的 `CmaasEngine`、类型化 `com.alibaba.dashscope.cmaas.Client`——提供按会话密钥协商、Intel TDX 证明校验、透明日志与端到端请求体加密。见 [CMaaS](guides/cmaas.md)。

## 旧版兼容 { #legacy }

3.x 新开发使用资源式客户端。冻结的 2.x API 保留在 `com.alibaba.dashscope.legacy_2x.*`；从旧版制品升级需要更改 import，该层计划在 4.0 移除。见[迁移指南](migrating.md)。
