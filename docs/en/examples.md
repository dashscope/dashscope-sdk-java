---
description: "Run Java SDK examples offline or against Model Studio, from chat and streaming to complete applications."
---
# Examples

Start with a runnable class, then use its guide to understand the SDK calls it makes. The examples are a separate Maven project under `examples/`; use a checkout or tag that matches your target SDK. See the [full repository catalog](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/README.md) for exact classes, inputs, and flags.

## Run your first example

Clone the [Java SDK repository](https://github.com/dashscope/dashscope-sdk-java). In its root, with JDK 8+ and Maven, install the SDK from that checkout into your local Maven repository:

```bash
mvn install -DskipTests -Dgpg.skip=true -Dmaven.javadoc.skip=true
```

=== "Offline: success and errors"

    ```bash
    mvn -q -f examples/pom.xml compile exec:java \
      -Dexec.mainClass=com.alibaba.dashscope.examples.engineering.testing.LocalMockDebugging
    ```

    No API key or cloud request. Look for response text, token usage, a typed exception, and an inline error response. The gateway listens on loopback; see [local mock debugging](guides/local-mock.md).

=== "Cloud: chat and streaming"

    ```bash
    export DASHSCOPE_API_KEY="<your-api-key>"
    mvn -q -f examples/pom.xml compile exec:java \
      -Dexec.mainClass=com.alibaba.dashscope.examples.atomic.chat.ChatCompletionsCreate
    ```

    Look for a complete reply and then incremental text. If needed, configure your region, workspace and model. See [configuration](guides/configuration.md). Cloud calls may incur charges.

## Find an example by capability

The following example class names are relative to `com.alibaba.dashscope.examples.`. Substitute the full name in `-Dexec.mainClass` above.

| I want to… | Example class | Learn how |
| --- | --- | --- |
| Chat or stream, synchronously or asynchronously | `atomic.chat.ChatCompletionsCreate`, `atomic.chat.ChatCompletionsCreateAsync` | [Chat and streaming](guides/chat.md), [async client](guides/async.md) |
| Ask a question about an image | `atomic.multimodal.MultimodalChatCreate` | [Multimodal](guides/multimodal.md) |
| Retrieve and rerank knowledge | `atomic.embeddings.EmbeddingsCreate`, `atomic.rerank.RerankCreate` | [Embeddings and rerank](guides/embeddings-rerank.md) |
| Generate media and track jobs | `atomic.images.ImagesGenerate`, `atomic.videos.VideosGenerate` | [Images and videos](guides/images-videos.md) |
| Synthesize, transcribe, or start a realtime session | `atomic.audio.*` — start with the guide's example for your transport and audio input | [Audio](guides/audio.md) |
| Upload data or monitor fine-tuning | `atomic.files.FilesManage`, `atomic.finetunes.FineTunesCreate` | [Files and fine-tuning](guides/files-finetunes.md) |
| Count tokens locally or remotely | `atomic.chat.TokenizationLocalCount`, `atomic.chat.TokenizationCount` | [Tokenization](guides/tokenization.md) |
| Call an app or get a structured decision | `atomic.apps.AppsCompletionsCreate`, `atomic.decision.DecisionCreate` | [App example](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/apps/AppsCompletionsCreate.java), [decision example](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/decision/DecisionCreate.java) |
| Run a managed agent and consume session events | `recipes.agentstudio.AgentStudioQuickStart` | [AgentStudio](guides/agentstudio.md) |
| Run confidential inference (CMaaS) with TEE attestation — interceptor, raw protocol JSON, caller-owned HTTP, local gateway or typed client | `engineering.cmaas.CmaasInterceptorUsage`, `CmaasProtocolProxyUsage`, `CmaasEngineUsage`, `CmaasGatewayServer`, `CmaasClientUsage` | [CMaaS](guides/cmaas.md) |

## Go from a call to an application

| Layer | What to look for |
| --- | --- |
| `01_atomic_capabilities` | One capability per class: request builders, typed responses, and inputs. |
| `02_advanced_engineering` | Inject a mock, cache results, switch regions with a circuit breaker, or watch two jobs with `engineering.batches.AsyncBatchWait`. |
| `03_agent_recipes` | Compose calls in a tool loop, a RAG pipeline, or a managed AgentStudio workflow. `recipes.responses.ResponsesToolLoop` validates tools and caps the number of rounds. |
| `04_real_world_scenarios` | The RAG, meeting, and triage harnesses default to local demos. `scenarios.triage.BatchTicketTriageHarness` shows how to resume a batch job and reconcile partial results. |

The three named batch and Responses examples run offline by default. See the repository catalog
above for exact commands and flags to opt in to the cloud.

After installing the SDK from the same checkout, run `mvn -f examples/pom.xml clean test` to exercise the example dry runs without a cloud key. The suite uses mock endpoints; hardware-dependent microphone input and the HTTPS batch-transcription download are not covered. Maven may still need to fetch dependencies on first use.

Use a test workspace for examples that create resources. Some audio examples need an input file or a microphone. The [legacy archive](https://github.com/dashscope/dashscope-sdk-java/tree/main/examples/legacy_2x) is not built by the examples project; use the [migration guide](migrating.md) when adapting a 2.x example.
