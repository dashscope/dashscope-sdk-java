---
description: "Java SDK 的原生对话协议、HTTP/SSE 与 WebSocket 传输，以及端点配置。"
---
# 协议与传输

`client.chat().completions()` 使用百炼原生 API。Java 不提供 Python SDK 的 `protocol=` 选项；把 `baseUrl(...)` 改成兼容模式端点，不会把请求体和响应解析切换成 OpenAI 或 Anthropic 兼容格式。

| 调用场景 | 传输方式 | API 入口 |
| --- | --- | --- |
| 非流式对话 | 原生请求，HTTP/JSON 响应 | `chat().completions().create(...)`；见[对话 API](chat.md)。 |
| 流式对话 | 同一原生接口，HTTP 响应使用 SSE | `chat().completions().createStreaming(...)`；按块迭代并关闭响应流。 |
| 双工语音和实时对话 | WebSocket | 按任务使用[语音资源](audio.md)；ASR/TTS 任务会话在 `start()` 时从 SDK 内部连接池获取连接，realtime/live 会话在 `connect()` 时建立专用连接，没有公开的 `client.wsConnection()` 入口。 |

## 端点与资源例外

- `baseUrl(...)` 设置 HTTP 端点，`wsBaseUrl(...)` 设置 WebSocket 端点；完整优先级见[配置指南](../guides/configuration.md)。
- `decision().create(...)` 在默认网关使用固定的兼容模式资源路径 `/compatible-mode/v1/systemone`。这是{{ javadoc("决策接口", "resources/decision/DecisionService.html") }}的路由，不是对话协议切换开关。

## 传输 API

| 类型 | 用途 |
| --- | --- |
| {{ javadoc("HttpTransport", "transport/HttpTransport.html") }} | 以 HTTP 发送请求、处理通用响应和传输选项。 |
| {{ javadoc("SseStream", "transport/sse/SseStream.html") }} | 低层 SSE 帧；应用代码通常使用 `ResponseStream<T>` 或 `Flowable<T>`。 |
| {{ javadoc("WsConnection", "transport/ws/WsConnection.html") }} | SDK 内部池管理的共享 WebSocket 连接，供 ASR/TTS 任务会话在 `start()` 时获取并多路复用；realtime/live 会话改为建立专用连接，不需要应用直接创建。 |
