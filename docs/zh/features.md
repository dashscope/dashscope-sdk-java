# 特性

3.0 SDK 是类型化、资源风格的客户端。一个 `DashScopeClient` 持有共享的 OkHttp 连接池；每项能力
以类型化资源的形式挂载其上，配有类型化请求参数（Lombok builder）与类型化响应。

## 资源一览

| 访问器 | 能力 | 指南 |
|---|---|---|
| `client.chat()` | 对话补全、流式、工具调用 | [对话与流式](guides/chat.md) |
| `client.embeddings()` | 文本向量化 | [向量化与重排](guides/embeddings-rerank.md) |
| `client.rerank()` | 文档重排序 | [向量化与重排](guides/embeddings-rerank.md) |
| `client.multimodal()` | 视觉语言理解 | [多模态](guides/multimodal.md) |
| `client.audio()` | 语音合成、识别、实时语音（开发中，接口可能变化） | [语音](guides/audio.md) |
| `client.images()` | 图像生成 | [图像与视频](guides/images-videos.md) |
| `client.videos()` | 视频生成 | [图像与视频](guides/images-videos.md) |
| `client.files()` | 文件上传 / 管理 | [文件与微调](guides/files-finetunes.md) |
| `client.models()` | 模型列表 | [文件与微调](guides/files-finetunes.md) |
| `client.fineTunes()` | 微调任务 | [文件与微调](guides/files-finetunes.md) |
| `client.deployments()` | 模型部署管理 | [文件与微调](guides/files-finetunes.md) |
| `client.apps()` | 应用调用 | [API 参考](reference.md) |
| `client.decision()` | 决策模型 | [API 参考](reference.md) |
| `client.tingwu()` | 听悟会议转写 | [语音](guides/audio.md) |
| `client.tokenization()` | Token 计数（远程 + 本地 BPE） | [分词器](guides/tokenization.md) |
| `client.agentStudio()` | 托管智能体：会话、线程、事件、记忆库、凭据库 | [AgentStudio](guides/agentstudio.md) |

## 同步与异步

`DashScopeAsyncClient` 完整镜像同步表面：

- 一元调用返回 `CompletableFuture<T>`；
- 流式调用返回 RxJava `Flowable<T>`；
- 任务运行在客户端持有的守护线程池上（可通过 `ClientOptions.executor` 自定义）；
- try-with-resources 关闭线程池。

## 类文本流式

同步流式返回 `ResponseStream<T>` —— `Iterable` + `AutoCloseable`。SDK 默认请求增量帧，每个
chunk 的 delta 就是内容增量；像遍历普通集合一样边遍历边输出。流遍历结束或关闭时连接随之释放。

## 类型化错误与诊断

失败抛出 unchecked 的 `DashScopeException` 子类（`AuthenticationException`、
`RateLimitException`、`ContentFilterException`、`ApiTimeoutException`……），携带 `code` 与
`request_id`。幂等的传输失败按退避策略重试（`maxRetries`）；`RequestOptions` 提供逐请求覆盖。
参见[错误与诊断](guides/errors.md)。

## 配置链与逐请求选项

凭据与端点按 系统属性 → 环境变量 → 配置文件 解析，builder 显式设置优先级最高。`ClientOptions`
覆盖 base URL、WebSocket base URL、region、workspace、超时、重试、自定义 `OkHttpClient`
（代理）与 executor；`RequestOptions` 逐调用覆盖超时、重试、API key、workspace、请求头与加密。
参见[配置](guides/configuration.md)。

## 加密通道

可选的 RSA 信封加密（`RequestOptions.enableEncryption(true)`）端到端保护敏感载荷；SDK 自动
获取并缓存网关公钥。

## 本地 Mock 调试

把 `baseUrl` 指向提供固定响应信封的本地 HTTP 服务器，即可在零外网调用（仅 loopback）、零 token
成本下演练成功与错误路径。参见[本地 Mock 调试](guides/local-mock.md)。

## 本地分词器

`TokenizerFactory` / `QwenTokenizer` 提供离线 BPE token 计数，词表带缓存 —— token 预算无需
网络往返。参见[分词器](guides/tokenization.md)。

## 冻结的 2.x facade

完整 2.x API 仍保留在 `com.alibaba.dashscope.legacy_2x` 下供既有代码使用；该表面已冻结，
新开发请使用 3.0 资源。参见[从 2.x 迁移](migrating.md)。

## 工程质量

- JDK 8+ 字节码（现代 JDK 上以 `release 8` 交叉校验）。
- 零静默错误：ErrorProne 门禁拒绝 3.0 包中的空 catch 与「打印堆栈后继续」式处理。
- 离线示例验证：`examples/` 中每个示例都在 CI 里对 mock 网关运行。