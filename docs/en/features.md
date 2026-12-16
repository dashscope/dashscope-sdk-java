---
description: "Java SDK features: resources, usage, protocols, configuration, development tools, and compatibility."
---
# Features

The DashScope Java SDK is a typed, resource-style client for Alibaba Cloud Model Studio. Core HTTP resources share the `DashScopeClient` OkHttp connection pool. Build requests with typed builders and read typed responses.

## Resource map { #resource-map }

| Capability | Client accessor | Guide |
| --- | --- | --- |
| Chat and tool calls | `client.chat()` | [Chat and streaming](guides/chat.md) |
| Multimodal understanding | `client.multimodal()` | [Multimodal](guides/multimodal.md) |
| Embeddings and rerank | `client.embeddings()`, `client.rerank()` | [Embeddings and rerank](guides/embeddings-rerank.md) |
| Image and video generation | `client.images()`, `client.videos()` | [Images and videos](guides/images-videos.md) |
| Speech and meetings | `client.audio()`, `client.tingwu()` | [Audio](guides/audio.md) |
| Files, models, and fine-tuning | `client.files()`, `client.models()`, `client.fineTunes()`, `client.deployments()` | [Files and fine-tuning](guides/files-finetunes.md) |
| Batch inference and Batch Chat | `client.batches()`, `client.batchChat()` | [Batches and Batch Chat](guides/batches.md) |
| Managed agents and Workflows | `client.agentStudio()` | [AgentStudio](guides/agentstudio.md) |
| Token counting | `client.tokenization()` | [Tokenization](guides/tokenization.md) |
| Applications and decisions | `client.apps()`, `client.decision()` | [Client resources](reference/resources.md) |

Find short calls in [capability recipes](guides/recipes.md), and source code and run commands in the [examples hub](examples.md).

## Sync and async { #sync-async }

- Use `DashScopeClient` for sync calls. `DashScopeAsyncClient` returns `CompletableFuture<T>` for unary operations and RxJava `Flowable<T>` for streaming. Manage client lifetime with try-with-resources.
- The async `audio()` accessor supports batch ASR only; duplex WebSocket sessions use the sync client. The audio module is still under development, so check for interface changes when upgrading.

See [async client](guides/async.md).

## Streaming { #streaming }

Chat streams return incremental output over SSE. Sync `createStreaming()` returns a closeable, iterable `ResponseStream<T>`; read the delta from each chunk and close the stream even when stopping early. Interrupted streams are not automatically resumed.

See [chat and streaming](guides/chat.md).

## Protocols and transport { #protocols }

- **Chat:** `chat().completions()` uses the native Model Studio API: HTTP/JSON for regular requests and SSE for streamed responses. Java has no `protocol` option for switching to OpenAI-compatible or Anthropic-compatible chat protocols. See [protocols and transport](reference/protocols.md).
- **Duplex audio:** speech and realtime APIs that need bidirectional transport use WebSocket. Choose an [HTTP or WebSocket audio API](guides/audio.md) for your task.

## Configuration and request options { #configuration }

Configuration resolves from explicit builder options → JVM system properties → environment variables → `~/.dashscope/config.toml` → defaults. The API key can also fall back to a saved key file. `ClientOptions` covers endpoints, region, workspace, timeouts, retries, custom OkHttp clients, and executors. Use `RequestOptions` to override timeout, retries, credentials, and headers per request.

See [configuration](guides/configuration.md).

## Errors and diagnosis { #errors }

Failed requests raise typed `DashScopeException` subclasses by default. Read the error code, HTTP status, and request ID. Non-streaming HTTP calls retry eligible failures according to policy. When investigating auth, rate limits, or network failures, capture both the request ID and error code.

See [errors and diagnosis](guides/errors.md).

## Local development { #local-development }

- **Mock debugging:** point `baseUrl` at a loopback mock gateway to exercise success and failure paths without a real API key. See [local mock debugging](guides/local-mock.md). The example project's Maven dry-run suite also checks examples that can run offline.
- **Tokenization:** use `client.tokenization().count()` for server-side counts or `TokenizerFactory.qwen()` with an available vocabulary to estimate budgets locally. First use may download the vocabulary. See [tokenization](guides/tokenization.md).

## SDK-specific capabilities { #sdk-specific }

- **Request envelope encryption:** opt in for an HTTP request with `enableEncryption(true)` in `RequestOptions`. The SDK fetches and caches the gateway public key. See [encrypted channel](guides/configuration.md).
- **Confidential inference (CMaaS):** four entry points sharing one verification pipeline — OkHttp `CmaasInterceptor`, raw-JSON `CmaasProtocolProxy`, caller-owned HTTP `CmaasEngine` and the typed `com.alibaba.dashscope.cmaas.Client` — with per-session key negotiation, Intel TDX attestation verification, transparency logs and end-to-end payload encryption. See [CMaaS](guides/cmaas.md).

## Legacy compatibility { #legacy }

Use 3.x resources for new code. The frozen 2.x API lives under `com.alibaba.dashscope.legacy_2x.*`; upgrading from the old artifact requires changing imports, and the facade is planned for removal in 4.0. See [migration](migrating.md).
