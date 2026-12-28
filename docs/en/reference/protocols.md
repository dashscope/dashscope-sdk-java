---
description: "Native chat, HTTP/SSE, WebSocket, and endpoint configuration for the Java SDK."
---
# Protocols and transport

`client.chat().completions()` uses the native Model Studio API. Java does not offer the Python SDK's `protocol=` setting. Pointing `baseUrl(...)` at a compatible-mode endpoint does not switch request formatting or response parsing to OpenAI or Anthropic compatibility.

| Surface | Transport | Entry point |
| --- | --- | --- |
| Regular chat | Native request and HTTP/JSON response | `chat().completions().create(...)`; see the [chat API](chat.md). |
| Streaming chat | Same native endpoint with an HTTP SSE response | `chat().completions().createStreaming(...)`; consume and close the stream. |
| Duplex speech and realtime voice | WebSocket | Choose the [audio resource](audio.md) for your task; ASR/TTS task sessions acquire a pooled connection at `start()`, while realtime/live sessions open a dedicated connection at `connect()` — there is no public `client.wsConnection()` entry point. |

## Endpoints and resource exceptions

- `baseUrl(...)` sets the HTTP endpoint; `wsBaseUrl(...)` sets the WebSocket endpoint. See [configuration](../guides/configuration.md) for precedence.
- `decision().create(...)` uses the fixed compatible-mode resource path `/compatible-mode/v1/systemone` on the default gateway. This is a {{ javadoc("decision resource", "resources/decision/DecisionService.html") }} route, not a chat protocol switch.

## Transport API

| Type | Role |
| --- | --- |
| {{ javadoc("HttpTransport", "transport/HttpTransport.html") }} | Sends HTTP requests and handles shared responses and transport options. |
| {{ javadoc("SseStream", "transport/sse/SseStream.html") }} | Low-level SSE frames; application code generally uses `ResponseStream<T>` or `Flowable<T>`. |
| {{ javadoc("WsConnection", "transport/ws/WsConnection.html") }} | Shared WebSocket connection pooled internally for ASR/TTS task sessions (acquired at `start()`); realtime/live sessions open dedicated connections instead. Applications do not create it directly. |
