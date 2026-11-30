# API Reference

The API reference is **generated automatically from source Javadoc** on every docs build
(`maven-javadoc-plugin` + Lombok delombok, so builder and getter members are included). It covers
every public package shipped in the jar — the 3.0 resources, types, transport, errors, config,
tokenization, AgentStudio, and the frozen `legacy_2x` facades.

[Open the full Javadoc](https://dashscope.github.io/dashscope-sdk-java/api/){ .md-button .md-button--primary }

!!! note "Local preview"
    Run `bash docs/serve.sh` to generate the Javadoc bundle and serve the site locally; the
    reference is then available at `/api/` on the preview server too.

## Entry points

| Class | Role |
|---|---|
| [DashScopeClient](https://dashscope.github.io/dashscope-sdk-java/api/com/alibaba/dashscope/DashScopeClient.html) | Sync client; 16 typed resource accessors (`chat()`, `audio()`, `agentStudio()`, …) |
| [DashScopeAsyncClient](https://dashscope.github.io/dashscope-sdk-java/api/com/alibaba/dashscope/DashScopeAsyncClient.html) | Async mirror: `CompletableFuture` + RxJava `Flowable` |
| [ClientOptions](https://dashscope.github.io/dashscope-sdk-java/api/com/alibaba/dashscope/ClientOptions.html) | Client-level configuration (endpoints, timeouts, retries, executor, HTTP client) |
| [RequestOptions](https://dashscope.github.io/dashscope-sdk-java/api/com/alibaba/dashscope/RequestOptions.html) | Per-request overrides (timeout, retries, headers, encryption) |

## Requests & responses

| Package | Contents |
|---|---|
| [types.completions](https://dashscope.github.io/dashscope-sdk-java/api/com/alibaba/dashscope/types/completions/package-summary.html) | `ChatCompletionCreateParams`, `ChatCompletion`, `ChatCompletionChunk`, `Delta` |
| [types.messages](https://dashscope.github.io/dashscope-sdk-java/api/com/alibaba/dashscope/types/messages/package-summary.html) | `Message` (user/system/assistant/tool factories), `ToolCall` |
| [types.common](https://dashscope.github.io/dashscope-sdk-java/api/com/alibaba/dashscope/types/common/package-summary.html) | `ResponseStream`, shared response bases |
| `types.*` | Per-capability params and results (audio, images, videos, embeddings, rerank, files, finetunes, …) |

## Errors

| Class | Role |
|---|---|
| [DashScopeException](https://dashscope.github.io/dashscope-sdk-java/api/com/alibaba/dashscope/errors/DashScopeException.html) | Root of the unchecked error family; carries `code` and `request_id` |
| [errors package](https://dashscope.github.io/dashscope-sdk-java/api/com/alibaba/dashscope/errors/package-summary.html) | `AuthenticationException`, `RateLimitException`, `ContentFilterException`, `ApiTimeoutException`, … |

## Resources & infrastructure

| Package | Contents |
|---|---|
| [resources](https://dashscope.github.io/dashscope-sdk-java/api/com/alibaba/dashscope/resources/package-summary.html) | Service implementations behind each client accessor |
| [applications.agentstudio](https://dashscope.github.io/dashscope-sdk-java/api/com/alibaba/dashscope/applications/agentstudio/package-summary.html) | Managed agents: sessions, threads, events, files, memory stores, vaults |
| [transport](https://dashscope.github.io/dashscope-sdk-java/api/com/alibaba/dashscope/transport/package-summary.html) | HTTP/SSE/WebSocket transport, retry and encryption internals |
| [config](https://dashscope.github.io/dashscope-sdk-java/api/com/alibaba/dashscope/config/package-summary.html) | Config chain resolution |
| [tokenization](https://dashscope.github.io/dashscope-sdk-java/api/com/alibaba/dashscope/tokenization/package-summary.html) | Local BPE tokenizer |
| [legacy_2x](https://dashscope.github.io/dashscope-sdk-java/api/overview-summary.html) | Frozen 2.x facades (see the Migration section) |