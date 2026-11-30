# API 参考

API 参考在每次文档构建时**从源码 Javadoc 自动生成**（`maven-javadoc-plugin` + Lombok delombok，
因此 builder 与 getter 成员也包含在内）。覆盖 jar 中发布的全部公共包 —— 3.0 资源、类型、传输层、
错误族、配置、分词器、AgentStudio，以及冻结的 `legacy_2x` facade。

[打开完整 Javadoc](https://dashscope.github.io/dashscope-sdk-java/api/){ .md-button .md-button--primary }

!!! note "本地预览"
    运行 `bash docs/serve.sh` 生成 Javadoc 包并在本地启动站点；预览服务器的 `/api/` 路径同样
    可以访问 API 参考。

## 入口类

| 类 | 作用 |
|---|---|
| [DashScopeClient](https://dashscope.github.io/dashscope-sdk-java/api/com/alibaba/dashscope/DashScopeClient.html) | 同步客户端；16 个类型化资源访问器（`chat()`、`audio()`、`agentStudio()`……） |
| [DashScopeAsyncClient](https://dashscope.github.io/dashscope-sdk-java/api/com/alibaba/dashscope/DashScopeAsyncClient.html) | 异步镜像：`CompletableFuture` + RxJava `Flowable` |
| [ClientOptions](https://dashscope.github.io/dashscope-sdk-java/api/com/alibaba/dashscope/ClientOptions.html) | 客户端级配置（端点、超时、重试、executor、HTTP client） |
| [RequestOptions](https://dashscope.github.io/dashscope-sdk-java/api/com/alibaba/dashscope/RequestOptions.html) | 逐请求覆盖（超时、重试、请求头、加密） |

## 请求与响应

| 包 | 内容 |
|---|---|
| [types.completions](https://dashscope.github.io/dashscope-sdk-java/api/com/alibaba/dashscope/types/completions/package-summary.html) | `ChatCompletionCreateParams`、`ChatCompletion`、`ChatCompletionChunk`、`Delta` |
| [types.messages](https://dashscope.github.io/dashscope-sdk-java/api/com/alibaba/dashscope/types/messages/package-summary.html) | `Message`（user/system/assistant/tool 工厂）、`ToolCall` |
| [types.common](https://dashscope.github.io/dashscope-sdk-java/api/com/alibaba/dashscope/types/common/package-summary.html) | `ResponseStream`、共享响应基类 |
| `types.*` | 各能力参数与结果（audio、images、videos、embeddings、rerank、files、finetunes……） |

## 错误

| 类 | 作用 |
|---|---|
| [DashScopeException](https://dashscope.github.io/dashscope-sdk-java/api/com/alibaba/dashscope/errors/DashScopeException.html) | unchecked 错误族根类；携带 `code` 与 `request_id` |
| [errors 包](https://dashscope.github.io/dashscope-sdk-java/api/com/alibaba/dashscope/errors/package-summary.html) | `AuthenticationException`、`RateLimitException`、`ContentFilterException`、`ApiTimeoutException`…… |

## 资源与基础设施

| 包 | 内容 |
|---|---|
| [resources](https://dashscope.github.io/dashscope-sdk-java/api/com/alibaba/dashscope/resources/package-summary.html) | 各客户端访问器背后的服务实现 |
| [applications.agentstudio](https://dashscope.github.io/dashscope-sdk-java/api/com/alibaba/dashscope/applications/agentstudio/package-summary.html) | 托管智能体：会话、线程、事件、文件、记忆库、凭据库 |
| [transport](https://dashscope.github.io/dashscope-sdk-java/api/com/alibaba/dashscope/transport/package-summary.html) | HTTP/SSE/WebSocket 传输、重试与加密内部实现 |
| [config](https://dashscope.github.io/dashscope-sdk-java/api/com/alibaba/dashscope/config/package-summary.html) | 配置链解析 |
| [tokenization](https://dashscope.github.io/dashscope-sdk-java/api/com/alibaba/dashscope/tokenization/package-summary.html) | 本地 BPE 分词器 |
| [legacy_2x](https://dashscope.github.io/dashscope-sdk-java/api/overview-summary.html) | 冻结的 2.x facade（见「迁移」分区） |