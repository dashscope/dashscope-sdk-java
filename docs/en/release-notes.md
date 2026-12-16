# Release Notes

The authoritative, per-release changelog is published on
[GitHub Releases](https://github.com/dashscope/dashscope-sdk-java/releases).
Documentation source version: **{{ sdk_version }}**. Published versions are listed below.

{{ release_notes }}

## Unreleased

- HappyOyster world-model Open API (`client.happyoyster().adventure()/directing()/acting()`): all
  41 endpoints across the three experience modes on workspace-scoped maas roots
  (`/api/v2/apps/happyoyster-1.0-<mode>/openapi/v1`), numeric `{code,message,data}` envelope
  mapping, full async twins and non-blocking `waitForWorldReady`; Directing adds
  pause/resume/rewind/instruct/update-script, Acting adds pause/resume/instruct.
- OpenAI-compatible chat (`client.openai().chat().completions()`): `create` / `createStreaming`
  (SSE) on `/compatible-mode/v1/chat/completions` with a flat request body; reuses the native chat
  types; typed text/image/audio/video input is available through `Message` parts factories and
  `ContentPart`; the native-only `incrementalOutput` knob is ignored on this route.
- OpenAI-compatible embeddings and images (`client.openai().embeddings()` / `.images()`): typed
  `OpenAiEmbeddingCreateParams` (flat `input`, `dimensions`) and `OpenAiImageGenerateParams`
  (qwen-image series, sync-only, size letter-`x`, family-aware reference-image limits); new
  `types.openai` response types.
- `openai()` namespace on both clients: `files()` delegates to the existing compatible-mode
  `BatchFilesService`; full async twins (`CompletableFuture` + `Flowable` streaming).
- WebRTC signaling helper (`client.audio().realtime().exchangeSdp(model, offerSdp)`): server-side
  SDP offer/answer exchange on `/webrtc/realtime` (`application/sdp`, verbatim bodies) for
  Qwen-Omni-Realtime WebRTC access; async twin on the async client.
- `oss()` namespace on both clients: public two-step OSS upload (`certificate` / `upload` /
  `uploadWithCertificate`, `Path` or `String` file) returning `oss://` references consumable by
  multimodal/video/image parameters; delegates to the existing internal uploader.
- image2video routing: `wan2.2-animate-*` / `wan2.2-s2v` / `videoretalk` now submit to the
  image2video task endpoint with per-family typed inputs (`videoUrl` / `audioUrl` /
  `refImageUrl` / `mode`); `Job.getVideoUrl()` also reads the nested `output.results.video_url`
  object shape.
- Synchronous digital-human image check: `client.videos().faceDetect(imageUrl)` →
  `FaceDetectResult` (`checkPass` / `humanoid`), async twin included.
- image2image routing: `qwen-mt-image*` / `wan2.5-i2i*` / `wanx2.1-imageedit` /
  `image-erase-completion` with per-family typed inputs; `qwen-mt-image-2.0` answers
  synchronously in `generate()`; `Job.getImageUrls()` also reads top-level scalar URL shapes.
- Image routing fixes: `qwen-image-*` and `vidu/*` models now ride the multimodal messages
  protocol (sync + async for qwen-image; async-only submit-and-wait for Vidu); reference images
  are no longer silently dropped. New typed knobs `responseFormat` / `promptExtendMode` /
  `enableThinking` on `ImageGenerateParams`.
- Video routing fix: `happyhorse-1.1-i2v` / `happyhorse-1.0-i2v` with `imageUrl(...)` now send
  `input.media=[{type:first_frame,...}]` instead of the legacy `input.img_url`.
- Audio generation (`client.audio().generation()`): typed tts-next contract
  (`textPrompt`/`references`/`channels`/...), plain JSON POST, audio delivered by
  `output.audio.url` (24h validity), async twin.
- **Behavior change**: `voiceDesign()` now follows the current voice-design contract — model
  `voice-enrollment`, actions `create_voice`/`list_voice`/`query_voice`/`delete_voice`, id field
  `voice_id`, required `prefix` (1-10 alphanumeric), optional `languageHints`. The deprecated
  `preferredName`/`language` request methods remain as source- and binary-compatible shims to
  `prefix`/singleton `languageHints`; `DesignedVoice.getVoice()` forwards to `getVoiceId()`.
  `DesignedVoice.getLanguage()` also remains for compatibility but throws an explicit migration
  error because the new response has no language field. The old `qwen-voice-design` short-action
  contract is no longer accepted server-side.
- Model compression (`client.fineTunes().compress()`): quantization template catalog `templates()`
  + compression `jobs()` (create/get/list/cancel/delete/logs/wait); create defaults to zero retries
  (no idempotency key), offset pagination with cross-page traversal, async twins (scheduler-driven
  wait).
- Responses API (`client.responses()`): create/get/delete, `inputItems().list` cursor pagination,
  SSE streaming (`ResponsesStream`: text/reasoning deltas, terminal full response), typed tool
  builders, session-cache header, async twin.
- Conversations API (`client.conversations()`): CRUD + items sub-resource, metadata validation,
  cursor pagination, async twin.
- Anthropic Messages API (`client.messages()`): create + SSE with client-side aggregation
  (`MessagesStream`/`MessageBuilder`), web-search billing-header injection, `anthropic-version`
  header, async twin.
- **Behavior change**: `models().list(pageNo, pageSize, provider, options)` now filters
  **server-side** (previously client-side on the current page only). `totalCount` reflects the
  filtered set; matches on other pages are no longer hidden.
- Models: server-side filter params (`ModelsListParams`), rich metadata (prices as strings,
  context windows, modalities), page traversal, `iter`/`listAll`/`isAvailable`, injected
  `servedRegion`/`workspace`/`serviceSite`, read-only `limits()`/`permissions()`, 60 s catalog
  cache with `refresh`.
- Config: region whitelist replaced by a safe DNS-label policy (unknown regions pass with a
  workspace; explicit `baseUrl` bypasses the endpoint mapping).
- `RegionRouter`/`AsyncRegionRouter`: explicit opt-in cross-region model discovery (no routing,
  no fallback).
- Deployments: id trim validation + exactly-once percent-encoding in paths; PTU throughput
  reservation requests are rejected before send (deferred feature).
- **Source compatibility**: `HttpTransport.executeGet` gained a `QueryParams` overload; a call
  passing a bare `null` literal for the query argument is now ambiguous and no longer compiles.
  Cast it explicitly: `executeGet(path, (Map<String, String>) null, module, options)`. Binary
  compatibility is unaffected.
- **Behavior change**: caller-supplied query maps with null values (e.g. `jobs().list(map, …)`)
  now skip those entries; previously the wire carried a bare `key` without `=`.
- Batches: OpenAI-compatible batch inference via `client.batches()` — compatible-mode file
  sub-resource (`files().upload/content/list/get/delete`), batch jobs
  (`create/get/list/cancel/wait`), local `validateInput`, and `downloadOutput`/`downloadError`
  result downloads. Cursor pagination (`CursorPage`/`AsyncCursorPage`), lowercase statuses,
  zero-retry create defaults. See [Batches and Batch Chat](guides/batches.md).
- Batch Chat: `client.batchChat().completions().create(...)` — queued synchronous discounted
  inference on the dedicated batch gateway; OpenAI flat body, non-streaming, 3600 s default
  timeout (custom 60..3600 s), zero retries by default.
- Async twins: `DashScopeAsyncClient.batches()/batchChat()`; async `wait` re-polls through a
  daemon scheduler without occupying worker threads.
- **Behavior change**: `HttpTransport` GET/DELETE/form paths accept absolute URLs, which now
  bypass the resolved base URL (used by compatible-mode endpoints); relative paths are unchanged.

## 3.0 highlights

The first 3.0 release rebuilds the SDK around a typed, resource-style client. Legacy calls remain available through frozen facades moved under `com.alibaba.dashscope.legacy_2x`. AgentStudio and `shared` are outside that frozen layer.

| Area | What's new |
|---|---|
| Resource-style client | One `DashScopeClient` entry point with 16 typed resources (`chat()`, `embeddings()`, `audio()`, `agentStudio()`, …), Lombok-builder request params and typed responses. See [Features](features.md). |
| Async client | Supported unary calls return `CompletableFuture<T>` and streams use RxJava `Flowable<T>`. The async audio accessor exposes batch ASR, not duplex sessions. See [Async Client](guides/async.md). |
| Text-like streaming | `createStreaming` returns `ResponseStream<T>` (`Iterable` + `AutoCloseable`) with incremental deltas by default. See [Chat and Streaming](guides/chat.md). |
| Typed errors | Unchecked `DashScopeException` family (`AuthenticationException`, `RateLimitException`, `ContentFilterException`, `ApiTimeoutException`, …) carrying `code`, HTTP status and `request_id`. See [Errors and Diagnosis](guides/errors.md). |
| Automatic retries | Non-streaming HTTP retries use the request settings and failure type, not operation idempotency. Supports backoff and `Retry-After` / `Retry-After-ms` / `X-Should-Retry`, with per-request overrides via `RequestOptions`. See [Errors and Diagnosis](guides/errors.md). |
| Config chain | Builder > system property > environment variable > `~/.dashscope/config.toml` > defaults; per-request `RequestOptions`. See [Configuration](guides/configuration.md). |
| Encrypted channel | Opt-in RSA envelope encryption (`RequestOptions.enableEncryption(true)`) with automatic gateway public-key fetch and caching. |
| AgentStudio | Managed-agent resources (agents, sessions, events, memory stores, vaults, …) decoupled from `legacy_2x`, with its own endpoint (`DASHSCOPE_AGENTSTUDIO_URL`) and single-pass SSE streams. See [AgentStudio](guides/agentstudio.md). |
| Local tokenizer | `TokenizerFactory.qwen()` counts offline when the vocabulary is available; it may download the vocabulary if missing. Remote counting is available via `tokenization().count`. See [Tokenization](guides/tokenization.md). |
| Frozen 2.x facade | APIs moved to `legacy_2x` are deprecated for removal in 4.0. AgentStudio and `shared` are not covered by that removal. See [Migrating from 2.x](migrating.md). |
| Engineering | JDK 8+ bytecode, ErrorProne checks, and CI mock dry-runs. Microphone recognition and batch transcription requiring HTTPS result downloads are excluded; archived legacy examples are not built. See [Examples](examples.md). |

## 2.x line

The 2.x generation (released through **v2.23.8**, November 2026) was built around
per-capability entry classes — `new Generation()`, `new MultiModalConversation()`,
`new ImageSynthesis()`, … — with checked `ApiException` / `NoApiKeyException` /
`InputRequiredException` and `ResultCallback` / `Flowable` streaming.

To keep using APIs moved to `com.alibaba.dashscope.legacy_2x` with the 3.x artifact, update imports and recompile. That layer is **frozen** and deprecated for removal in 4.0. See [Legacy 2.x](legacy.md) for the package mapping and [Migrating from 2.x](migrating.md) for the entry-point table.
Per-release 2.x changelogs remain available on
[GitHub Releases](https://github.com/dashscope/dashscope-sdk-java/releases).
