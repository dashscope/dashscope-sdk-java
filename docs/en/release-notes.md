# Release Notes

The authoritative, per-release changelog is published on
[GitHub Releases](https://github.com/dashscope/dashscope-sdk-java/releases).
Current SDK version: **{{ sdk_version }}**.

{{ release_notes }}

## {{ sdk_version }} — the 3.0 generation

The first 3.0 release. The SDK is rebuilt around a single typed, resource-style client while the
complete 2.x API is preserved (frozen) under `com.alibaba.dashscope.legacy_2x`.

| Area | What's new |
|---|---|
| Resource-style client | One `DashScopeClient` entry point with 16 typed resources (`chat()`, `embeddings()`, `audio()`, `agentStudio()`, …), Lombok-builder request params and typed responses. See [Features](features.md). |
| Async mirror | `DashScopeAsyncClient` mirrors the sync surface: `CompletableFuture<T>` for unary calls, RxJava `Flowable<T>` for streaming, on a client-owned daemon executor. See [Async Client](guides/async.md). |
| Text-like streaming | `createStreaming` returns `ResponseStream<T>` (`Iterable` + `AutoCloseable`) with incremental deltas by default. See [Chat and Streaming](guides/chat.md). |
| Typed errors | Unchecked `DashScopeException` family (`AuthenticationException`, `RateLimitException`, `ContentFilterException`, `ApiTimeoutException`, …) carrying `code`, HTTP status and `request_id`. See [Errors and Diagnosis](guides/errors.md). |
| Automatic retries | Idempotent transport failures retried with exponential backoff and jitter; honors `Retry-After` / `Retry-After-ms` / `X-Should-Retry`; per-request overrides via `RequestOptions`. |
| Config chain | Builder > system property > environment variable > `~/.dashscope/config.toml` > defaults; per-request `RequestOptions`. See [Configuration](guides/configuration.md). |
| Encrypted channel | Opt-in RSA envelope encryption (`RequestOptions.enableEncryption(true)`) with automatic gateway public-key fetch and caching. |
| AgentStudio | Managed-agent resources (agents, sessions, events, memory stores, vaults, …) decoupled from `legacy_2x`, with its own endpoint (`DASHSCOPE_AGENTSTUDIO_URL`) and single-pass SSE streams. See [AgentStudio](guides/agentstudio.md). |
| Local tokenizer | Offline Qwen BPE token counting (`TokenizerFactory.qwen()`) with cached vocab, plus remote `tokenization().count`. See [Tokenization](guides/tokenization.md). |
| Frozen 2.x facade | All 2.x classes moved to `com.alibaba.dashscope.legacy_2x.*`, deprecated for removal in 4.0. See [Migrating from 2.x](migrating.md). |
| Engineering | JDK 8+ bytecode, ErrorProne zero-silent-error gate, and an offline example suite — every example in `examples/` runs against a mock gateway in CI. |

## 2.x line

The 2.x generation (released through **v2.23.8**, November 2026) was built around
per-capability entry classes — `new Generation()`, `new MultiModalConversation()`,
`new ImageSynthesis()`, … — with checked `ApiException` / `NoApiKeyException` /
`InputRequiredException` and `ResultCallback` / `Flowable` streaming.

The complete 2.x API is preserved for backward compatibility under
`com.alibaba.dashscope.legacy_2x` in the 3.0 artifact, so existing code keeps compiling
after an import update. It is **frozen**: new capabilities land only in the 3.0 client,
and the facades are deprecated for removal in 4.0. See [Legacy 2.x](legacy.md) for the
package mapping and [Migrating from 2.x](migrating.md) for the entry-point table.
Per-release 2.x changelogs remain available on
[GitHub Releases](https://github.com/dashscope/dashscope-sdk-java/releases).