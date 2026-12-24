# DashScope Java SDK 3.0 Examples

English | [中文](README_zh.md)

The examples use a four-layer structure (design document §8): one file per capability, minimal
runnable programs, and class names in the form `<resource><verb>`. The API key is read only from
`DASHSCOPE_API_KEY` (or `-Ddashscope.api.key=`). If it is missing, the example prints setup
instructions and exits with a non-zero status.

```
01_atomic_capabilities/    # Atomic capabilities: one API per file
02_advanced_engineering/   # Engineering: retry/circuit breaking, caching, local mock debugging
03_agent_recipes/          # Agent recipes: function calling, RAG, AgentStudio
04_real_world_scenarios/   # Scenario harnesses: customer service, production RAG, meetings, ticket triage
legacy_2x/                 # 66 archived 2.x examples (not compiled); see legacy_2x/README.md
```

The active four-layer examples use the 3.0 API under the `com.alibaba.dashscope` root package.
The `legacy_2x/` directory retains the historical FQCNs. To reuse those examples with 3.0, change
2.x imports to `com.alibaba.dashscope.legacy_2x.*` and AgentStudio imports to
`com.alibaba.dashscope.applications.agentstudio.*`; see the archive README for details.
All public top-level types in the SDK's `legacy_2x` package carry type-level `@Deprecated`
annotations, so javac reports their use as deprecated. Package declarations retain only
`@deprecated` Javadoc tags for Java 8 compatibility. AgentStudio and `shared` are not deprecated.

## Setup

```bash
# From the repository root, install the SDK locally first (the examples resolve version 3.0.3)
JAVA_HOME=<jdk8+> mvn install -DskipTests -Dgpg.skip=true -Dmaven.javadoc.skip=true

export DASHSCOPE_API_KEY=sk-...
# Optional: DASHSCOPE_REGION / DASHSCOPE_WORKSPACE / DASHSCOPE_BASE_URL
```

Run examples from the repository root, using `RUN` as the command prefix for the tables below:

```bash
RUN="mvn -q -f examples/pom.xml compile exec:java -Dexec.mainClass="
$RUN com.alibaba.dashscope.examples.atomic.chat.ChatCompletionsCreate
```

You can also run `mvn -o -f examples/pom.xml compile` first and then invoke `java -cp` directly,
with `examples/target/classes` and the SDK jar on the classpath.

Examples that write files never overwrite existing files. Audio playback examples degrade
gracefully when no sound device is available (or when `--no-play` is supplied). Real API calls may
incur charges. Batch-job examples print the `task_id` before waiting, so an interrupted run can be
resumed with `--task-id` instead of submitting and paying for the same job again.

## Dry Runs (Local and CI)

```bash
mvn -f examples/pom.xml clean test
```

> `examples/` is a standalone Maven project and is not declared as a `<module>` in the root
> `pom.xml`. In `build-and-test.yml`, the test job runs `mvn install -DskipTests -Dgpg.skip=true`
> after the root `mvn clean test` and before the command above. This ensures that clean example
> compilation and MockWebServer dry runs use the SDK from the same checkout rather than a published
> version. Run the SDK installation command from [Setup](#setup) before local verification as well.
> Both the SDK and examples default to JDK 8 source/target 8 compilation. On JDK 9+, the
> `jdk9-plus` profile automatically enables release 8 API checking.
>
> Formatting checks remain separate: the `./*/src/.*java` filters in `lint.sh` and `linter.yml`
> match the three files under `examples/src/test/java/` (`ExamplesDryRunTest`,
> `DryRunDispatcher`, and `MockWs`), which must comply with google-java-format (100-column limit).
> The other 125 files (59 active four-layer files: 57 runnable examples plus the two shared support
> classes `ExampleSupport`/`AudioCommon`, and 66 archived `legacy_2x/` examples) are outside this
> formatting gate; the archived examples are not compiled.

`ExamplesDryRunTest` uses MockWebServer to emulate every HTTP/SSE/WebSocket endpoint and runs each
example's `main` method in a child JVM, with apiKey/baseUrl/wsBaseUrl pointing to the mock via `-D`.
It asserts a zero exit code. Job and voice flows run against local fixtures, including HTTPS
transcription downloads and a test-only Java Sound provider, so `AsrJobsTranscribe` and
`AsrMicrophoneRecognize` need no real network or hardware. `SandboxWebUiOpen` needs Node and a
real Sandbox; its wait/close behavior is tested separately. `TokenizationLocalCount` runs offline; its dry run injects a synthetic vocab
through `DASHSCOPE_QWEN_VOCAB` and does not download from ModelScope.
The five CMaaS examples are also excluded from this dry-run backend, which does not implement
key negotiation. All are compiled; the root `CmaasExamplesTest` checks typed calls, protocol proxy,
interceptor and local gateway (including SSE), while `CmaasEngineTest` checks Engine recovery and
resending against a local gateway with real key negotiation.

## 01 Atomic Capabilities: Text, Multimodal, and Embeddings

| Capability | Class (omit the `com.alibaba.dashscope.examples.atomic.` prefix) | API path | Arguments appended to `$RUN<class>` |
|---|---|---|---|
| Chat completions (sync + SSE) | `chat.ChatCompletionsCreate` | `client.chat().completions().create / createStreaming` | None |
| Chat completions (async Future/Flowable) | `chat.ChatCompletionsCreateAsync` | `asyncClient.chat().completions().create / createStreaming` | None |
| Chat completions (J7 encrypted channel) | `chat.ChatCompletionsCreateEncrypted` | `create(params, RequestOptions.enableEncryption(true))` | None |
| Structured output (`json_object` / `json_schema`) | `chat.ChatCompletionsResponseFormat` | `create(params)` with `responseFormat` | None |
| Web search (`prepend_search_result` sources-first streaming) | `chat.ChatCompletionsSearchOptions` | `createStreaming(params)` with `enableSearch` + `searchOptions` | None |
| Token counting | `chat.TokenizationCount` | `client.tokenization().count` | None |
| Local tokenization (offline BPE) | `chat.TokenizationLocalCount` | `TokenizerFactory.qwen()` (no apiKey required) | None |
| Multimodal chat (image + text) | `multimodal.MultimodalChatCreate` | `client.multimodal().chat().create / createStreaming` | None |
| Text embeddings | `embeddings.EmbeddingsCreate` | `client.embeddings().create` | None |
| Reranking | `rerank.RerankCreate` | `client.rerank().create` | None |
| Text-to-image (job) | `images.ImagesGenerate` | `client.images().generate / jobs().create/wait/fetch/list` | None |
| Text-to-video (job) | `videos.VideosGenerate` | `client.videos().generate / jobs().*` | None |
| File management | `files.FilesManage` | `client.files().upload/list/get/delete` | None |
| Model listing | `models.ModelsList` | `client.models().list/get` | None |
| Fine-tuning jobs | `finetunes.FineTunesCreate` | `client.fineTunes().list/get` | None |
| Model deployments | `deployments.DeploymentsManage` | `client.deployments().list/get` | None |
| Application calls (App) | `apps.AppsCompletionsCreate` | `client.apps().completions().create / createStreaming` | None (`DASHSCOPE_APP_ID`) |
| Decision model | `decision.DecisionCreate` | `client.decision().create` | None |

## 01 Atomic Capabilities: Audio (omit the `atomic.audio.` prefix)

| Capability | Class | API path | Arguments |
|---|---|---|---|
| WebSocket duplex recognition | `AsrWebsocketRecognize` | `client.audio().asr().createSession` | `<input.wav> [output.txt]` (16 kHz, mono, 16-bit) |
| HTTP short-audio recognition | `AsrHttpRecognize` | `client.audio().asr().recognize` | `<input.wav> [output.txt]` |
| HTTP streaming recognition (SSE) | `AsrHttpStreamRecognize` | `client.audio().asr().recognizeStream` | `<input.wav> [output.txt]` |
| HTTP recorded-file recognition (job) | `AsrJobsTranscribe` | `client.audio().asr().transcribe` (jobs create + wait) | `<https-audio-url> [output.txt]` |
| Real-time microphone recognition | `AsrMicrophoneRecognize` | `client.audio().asr().createSession` | `[--seconds 5] [--output mic.txt] [--recording take.wav]` |
| One-shot HTTP synthesis | `TtsHttpSynthesize` | `client.audio().tts().synthesize` | `<text> <out.wav> [--no-play]` |
| HTTP streaming synthesis | `TtsHttpStreamSynthesize` | `client.audio().tts().stream` | `<text> <out.wav> [--no-play]` |
| WebSocket streaming synthesis | `TtsWebsocketConnect` | `client.audio().tts().createSession` | `<text> <output.wav> [--no-play]` |
| Voice clone management | `VoiceCloneManage` | `client.audio().voices().create/get` | `<https-reference-audio-url> [voice.json]` |
| TingWu offline job | `TingWuJobsCreate` | `client.tingwu().jobs().create/wait` | `<https-url> <app-id> [result.json]` |
| Sequential TTS sessions, pooled reuse | `AudioConnectionReuse` | `client.audio().tts().createSession` (five sequential sessions) | `<text> <new directory>` |
| Sequential ASR sessions, pooled reuse | `AsrConnectionReuse` | `client.audio().asr().createSession` (three sequential sessions) | `<input.wav> <new directory>` |
| Sequential TTS sessions, pooled reuse | `TtsConnectionReuse` | `client.audio().tts().createSession` (three sequential sessions) | `<text> <new directory>` |
| Qwen Live delegation dialog | `QwenLiveDialog` | `client.audio().live().connect` (duplex VAD + Responses delegation) | `input.wav output.wav [--no-play]`; requires workspace or explicit WebSocket URL |
| Single-turn Omni voice dialog | `RealtimeOmniDialog` | `client.audio().realtime().connect` (commit + createResponse) | `input.wav output.wav [--no-play]` |
| Qwen-Audio voice dialog | `RealtimeQwenAudioDialog` | Same as above (flat audio format parameters) | Same as above |
| Real-time speech translation | `RealtimeTranslation` | Same as above (server VAD + endSession) | `input.wav output.wav [--no-play]` |

## 02 Engineering (omit the `engineering.` prefix)

| Capability | Class | Description |
|---|---|---|
| Backoff retry + cross-region circuit breaking | `resilience.CircuitBreakerRetry` | Includes two local HttpServers; no API key required |
| Client-side semantic cache | `cache.ClientSideCache` | Skips the chat call after an embedding cosine-similarity cache hit |
| Local mock debugging | `testing.LocalMockDebugging` | Includes an HttpServer and demonstrates error paths and `raiseOnError(false)` |
| CMaaS typed client | `cmaas.CmaasClientUsage` | Synchronous and streaming calls with internal session recovery |
| CMaaS caller-owned HTTP | `cmaas.CmaasEngineUsage` | encrypt → HTTP/SSE send → recover and resend on 422 → decrypt |
| CMaaS OkHttp interceptor | `cmaas.CmaasInterceptorUsage` | Automatic or explicit OpenAI / Anthropic / native DashScope protocol selection |
| CMaaS raw-JSON protocol proxy | `cmaas.CmaasProtocolProxyUsage` | Direct ProtocolProxy calls in three formats, synchronous and streaming |
| CMaaS local gateway server | `cmaas.CmaasGatewayServer` | Loopback-only HTTP/SSE relay for three formats, with `/healthz` |

### CMaaS configuration

Set `DASHSCOPE_API_KEY` and `CMAAS_MODEL` to an enabled confidential inference model.
Optional `CMAAS_ENDPOINT` maps to `Options.setEndpoint()`, takes highest priority, and retains
its `/api/v1/services` address format. Without it, CMaaS uses the SDK's `baseUrl`, `workspace`,
and `region` resolution, including JVM properties, `DASHSCOPE_BASE_URL`, `DASHSCOPE_WORKSPACE`,
`DASHSCOPE_REGION`, and the configuration file. `baseUrl` ends at `/api/v1`; CMaaS adds
`/services` before applying model routing. Explicit configuration is available through
`Options.setBaseUrl()`, `setWorkspace()`, and `setRegion()`.

All five CMaaS samples are active examples in `02_advanced_engineering`, using the
`com.alibaba.dashscope.examples.engineering.cmaas` package. From the repository root:

```bash
# Choose any of the five class names in the table above.
EXAMPLE=CmaasClientUsage
mvn -q -f examples/pom.xml compile exec:java \
  -Dexec.mainClass=com.alibaba.dashscope.examples.engineering.cmaas.$EXAMPLE
```

`CmaasInterceptorUsage` defaults to `auto` for all three protocols (three calls); add
`-Dexec.args=openai`, `anthropic`, or `dashscope` to select an explicit interceptor (one call).
`CmaasProtocolProxyUsage` directly uses the proxy API and defaults to six calls (sync + stream
per protocol); the same argument limits it to two calls. Both examples create one `Client` without
binding a model and pass `model` in each request body, so the same client can call different
models. Real calls may incur charges.

`CmaasGatewayServer` is a long-running local service, not a one-shot API call. It listens only on
`127.0.0.1`, defaults to port 8080 (`PORT` overrides it), and stops on Enter. It requires an API key;
each incoming request supplies its own enabled CMaaS `model`, so `CMAAS_MODEL` is not required.
It accepts POST on `/v1/chat/completions`, `/v1/messages`, and
`/api/v1/services/aigc/text-generation/generation`; GET `/healthz` checks readiness. Request bodies
are limited to 1 MiB. Unknown routes are rejected, caller credentials and hop-by-hop headers are
not forwarded, and SSE output is flushed as it arrives. This unauthenticated loopback example is
not a public gateway.

`mvn -f examples/pom.xml compile` checks all five sources. The root `mvn test` also compiles them
as test sources and verifies their call paths and Engine HTTP/SSE recovery against a local mock
gateway, without calling a live service.

## 03 Agent Recipes (omit the `recipes.` prefix)

| Capability | Class | API path |
|---|---|---|
| Multi-turn function-calling loop | `chat.ToolCallLoop` | `client.chat().completions().create(tools)` |
| RAG expert system | `rag.RagExpertSystem` | Embeddings + rerank + chat pipeline |
| AgentStudio quick start | `agentstudio.AgentStudioQuickStart` | `client.agentStudio()`: environments/agents/sessions/events.stream(SSE)/archive |
| AgentStudio scheduled deployments | `agentstudio.AgentStudioDeploymentsManage` | `deployments().create/run/listRuns` (`DASHSCOPE_AGENT_ID`) |
| AgentStudio memory stores | `agentstudio.AgentStudioMemoryStores` | `memoryStores()`: store/memory lifecycle, versions, redact |
| AgentStudio Dynamic Workflows | `agentstudio.AgentStudioDynamicWorkflows` | Published definitions, versions, explicit nulls, Agent bindings and archive cleanup |
| Sandbox lifecycle | `agentstudio.SandboxCreate` | Official image enum → template/build/instance → release and template cleanup |
| Sandbox Agent chat | `agentstudio.SandboxAgentChat` | Managed Harness chat and instance release; keep the template (optional: `OPENCLAW`) |
| Sandbox instance management | `agentstudio.SandboxManage` | `sandboxes().list/get/pause/resume/release` + paged template listing; cleans up on exit |
| Sandbox template files | `agentstudio.SandboxTemplateFiles` | Multipart upload + signed `prepareUpload/uploadContent/complete`, download verification, delete |
| Sandbox Agent browsing | `agentstudio.SandboxAgentBrowse` | `templateConfigInfo`, cursor-paged instances/sessions, turn history; releases instance, keeps template |
| Native Sandbox Web UI | `agentstudio.SandboxWebUiOpen` | Open local UI and close on Enter (optional argument: `OPENCLAW`) |

Sandbox examples require `DASHSCOPE_BASE_URL` and `DASHSCOPE_API_KEY`. Model settings are independent: optional
`DASHSCOPE_MODEL_BASE_URL`, `DASHSCOPE_MODEL_API_KEY`, and `DASHSCOPE_MODEL`; configure a working model for chat.
For Web UI, optionally set `DASHSCOPE_SANDBOX_ID` to reuse an instance or `DASHSCOPE_SANDBOX_TEMPLATE_ID` to create
an instance from a template. Closing preserves borrowed resources. Native UI requires Node and a real Sandbox;
CI verifies its waiting/cleanup branches, while the other five examples run against MockWebServer.

The other AgentStudio recipes use the shared business package under
`com.alibaba.dashscope.applications.agentstudio`. The `applications` package is only a grouping;
the entry point remains `client.agentStudio()`. The 3.0 `baseUrl` does not apply to AgentStudio.
Region and workspace follow the client configuration, and `DASHSCOPE_AGENTSTUDIO_URL` can specify
a custom endpoint directly.

## 04 Scenario Harnesses (omit the `scenarios.` prefix)

| Scenario | Class | Description |
|---|---|---|
| Customer-service voice workflow | `customerservice.CustomerServiceAssistant` | Multi-turn function-calling conversation |
| Production-grade RAG | `rag.ProductionRagHarness` | Offline by default (includes two regional HttpServers); set `RAG_HARNESS_LIVE=1` for real services |
| Real-time audio meeting | `meeting.RealtimeMeetingHarness` | Offline scripted replay by default (including reconnection and business-failure fallback); set `MEETING_HARNESS_LIVE=1` for real-time TingWu |
| Ticket triage | `triage.TicketTriageHarness` | Offline in-process decision backend by default; set `TRIAGE_HARNESS_LIVE=1` for the decision model |

## Path to Production

The examples remain minimal and runnable. For production guidance, see the circuit-breaking,
caching, and mock examples in layer 02 and the three harnesses in layer 04. The internal document
`../md/dashscope-3.0-migration.md` (not distributed with this repository) covers error-code
semantics; see `legacy_2x/README.md` for archived 2.x examples.
