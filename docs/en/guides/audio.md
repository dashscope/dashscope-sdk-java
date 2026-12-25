# Audio (TTS / ASR / Realtime / Qwen Live)

`client.audio()` groups speech synthesis, recognition, realtime dialog, Qwen Live, voices and
hotword resources. TingWu meeting transcription lives at `client.tingwu()`. These APIs use the
3.x `resources.audio` and `types.audio` packages; they do not require `legacy_2x.audio.live`.

## Choose the API

Each interface below has its own purpose, parameters, result and short call example.
See the runnable examples for complete send/receive workflows. Calls in the table start at
`client.audio()`, except TingWu and async transcription.

| Task | Interface | Result |
| --- | --- | --- |
| [One-shot synthesis with metadata](#tts-synthesize) | `tts().synthesizeResult(...)` | `TtsSynthesisResult` |
| [One-shot audio bytes](#tts-synthesize) | `tts().synthesize(...)` | `byte[]` |
| [HTTP streaming synthesis](#tts-stream) | `tts().stream(...)` | `ResponseStream<byte[]>` |
| [WebSocket synthesis](#tts-session) | `tts().createSession(...)` | `SynthesisSession` |
| [Short-audio recognition](#asr-recognize) | `asr().recognize(...)` | `AsrRecognizeResult` |
| [Streaming recognition results](#asr-stream) | `asr().recognizeStream(...)` | `ResponseStream<AsrRecognizeResult>` |
| [Realtime recognition](#asr-session) | `asr().createSession(...)` | `RecognitionSession` |
| [File transcription](#asr-transcribe) | `asr().transcribe(...)` | `Job` |
| [Transcription jobs](#asr-jobs) | `asr().jobs()` | `JobsService` |
| [Async file transcription](#asr-async) | `asyncClient.audio().asr().transcribe(...)` | `CompletableFuture<Job>` |
| [Qwen-Audio dialog](#realtime-qwen) | `realtime().connect(...)` | `RealtimeSession` |
| [Omni dialog](#realtime-omni) | `realtime().connect(...)` | `RealtimeSession` |
| [Live translation](#realtime-translation) | `realtime().connect(...)` | `RealtimeSession` |
| [Qwen Live duplex dialog](#qwen-live) | `live().connect(...)` | `QwenLiveSession` |
| [Voice cloning](#voices) | `voices()` | `VoicesService` |
| [Voice design](#voice-design) | `voiceDesign()` | `VoiceDesignService` |
| [ASR vocabularies](#vocabularies) | `vocabularies()` | `VocabulariesService` |
| [Paraformer phrases](#phrases) | `phrases()` | `PhrasesService` |
| [TingWu offline transcription](#tingwu-jobs) | `client.tingwu().jobs()` | `TingWuJobsService` |
| [TingWu realtime transcription](#tingwu-realtime) | `client.tingwu().realtime(...)` | `TingWuRealtimeSession` |

These service methods also have overloads taking `RequestOptions`. For listeners, use
Realtime / Live `createSession(...)`, register the listener, then call `session.connect()`.
ASR / TTS `createSession(...)` does not open a connection; `session.start()` starts the task.

### Prerequisites

- Configure `DASHSCOPE_API_KEY`; for a workspace-scoped gateway, set `DASHSCOPE_WORKSPACE`
  and the appropriate region. Client builder settings are also available; see
  [Configuration](configuration.md). Never put the key in code or logs.
- Match model names, voices, audio formats and sample rates to your deployment. The models
  below are examples, not an exhaustive availability list.
- These snippets assume a reusable `DashScopeClient client`, closed when the application exits.
  `pcm16k` is a prepared `byte[]` of 16 kHz, mono, little-endian PCM16 without a WAV header;
  `audioUrl` is a complete-audio HTTPS URL accessible to the service. Wrap PCM output into WAV
  yourself when needed.
- Pace realtime input by its audio duration. `AudioPacer.bytesPer100ms(16000)` is 3200 bytes;
  the last frame may contain less than 100 ms. The SDK does not automatically convert PCM
  formats, enforce a fixed frame length or grant model access.

## Text-to-speech

### One-shot synthesis: `tts().synthesizeResult()` { #tts-synthesize }

`synthesize(...)` and its `RequestOptions` overload retain the 3.0.x `byte[]` return type
for SSE audio. The public `tts().http()` service retains the same byte-array overloads for
already-compiled callers. Use the additive `synthesizeResult(...)` API when you need metadata
or a JSON audio-download result.

`synthesizeResult(...)` returns `TtsSynthesisResult`. SSE audio is aggregated into
`getAudioData()`. For a JSON download result, read `getUrl()`, `getId()` and `getExpiresAt()`.
Use `hasAudioData()` / `hasAudioUrl()` to distinguish the forms, and `getRequestId()` /
`getUsage()` for diagnostics and usage accounting.

```java
import com.alibaba.dashscope.types.audio.TtsSynthesisResult;
import com.alibaba.dashscope.types.audio.TtsSynthesizeParams;

TtsSynthesisResult result = client.audio().tts().synthesizeResult(
    TtsSynthesizeParams.builder()
        .model("qwen-audio-3.1-tts-flash")
        .voice("longanhuan_v3.1")
        .text("Hello from DashScope")
        .format("pcm")
        .sampleRate(24000)
        .build());
byte[] pcm = result.getAudioData();
String downloadUrl = result.getUrl();
```

The service requires `voice`, and it must belong to the selected model's supported voices.
`format("pcm")` produces raw PCM, not a WAV header. One-shot synthesis holds all audio in memory.

### HTTP streaming synthesis: `tts().stream()` { #tts-stream }

Use the same `TtsSynthesizeParams` to receive audio byte chunks for incremental playback or file output:

```java
import com.alibaba.dashscope.types.audio.TtsSynthesizeParams;
import com.alibaba.dashscope.types.common.ResponseStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;

try (OutputStream output = Files.newOutputStream(
        Paths.get("reply.pcm"), StandardOpenOption.CREATE_NEW);
    ResponseStream<byte[]> stream = client.audio().tts().stream(
        TtsSynthesizeParams.builder()
            .model("qwen-audio-3.1-tts-flash")
            .voice("longanhuan_v3.1")
            .text("Hello from DashScope")
            .format("pcm")
            .sampleRate(24000)
            .build())) {
  for (byte[] chunk : stream) {
    output.write(chunk);
  }
}
```

The stream delivers audio bytes only, without requestId or usage result objects; usage-only
frames are not delivered as audio. It requires an SSE audio response; use `synthesizeResult()` for
the JSON audio-URL form. Business errors throw and stop delivery even with `raiseOnError(false)`.

??? example "Full runnable example: TtsHttpSynthesize.java (auto-synced)"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/audio/TtsHttpSynthesize.java"
    ```

### WebSocket synthesis: `tts().createSession()` { #tts-session }

Create a session with `TtsSessionParams`. `start()` waits for `task-started`; send text multiple
times, then `stop()` sends `finish-task`. Continue consuming audio until the task ends;
finishing the text upload does not mean synthesis has completed.

```java
import com.alibaba.dashscope.resources.audio.SynthesisSession;
import com.alibaba.dashscope.types.audio.TtsSessionParams;
import java.io.ByteArrayOutputStream;

try (SynthesisSession session = client.audio().tts().createSession(
    TtsSessionParams.builder()
        .model("qwen-audio-3.1-tts-flash")
        .voice("longanhuan_v3.1")
        .format("pcm")
        .sampleRate(24000)
        .build())) {
  session.start();
  session.sendText("Hello, ");
  session.sendText("DashScope.");
  session.stop();
  ByteArrayOutputStream audio = new ByteArrayOutputStream();
  for (byte[] chunk : session.audioChunks()) {
    audio.write(chunk);
  }
  if (session.getLastResponse() == null
      || !"task-finished".equals(session.getLastResponse().getEvent())) {
    throw new IllegalStateException("synthesis did not finish");
  }
  System.out.println(audio.size());
}
```

`audioChunks()` and `events()` are mutually exclusive, single-use views. To receive both
audio and events, use `SynthesisListener.onAudio(...)` / `onEvent(...)`, not two pull readers.
Examples: `TtsWebsocketConnect`, `TtsConnectionReuse`.

## Speech recognition

### Short-audio recognition: `asr().recognize()` { #asr-recognize }

`AsrRecognizeParams.audio(...)` accepts an HTTPS URL or a local file path; the SDK uploads
local files before recognition. `oss://` is only for references returned by SDK uploads,
not arbitrary OSS object paths. Qwen-Audio-ASR requests should explicitly provide `format`
and `sampleRate`: the service requires them, and the builder does not fill them in.

```java
import com.alibaba.dashscope.types.audio.AsrRecognizeParams;
import com.alibaba.dashscope.types.audio.AsrRecognizeResult;

AsrRecognizeResult result = client.audio().asr().recognize(
    AsrRecognizeParams.builder()
        .model("qwen-audio-3.1-asr-flash")
        .audio("speech.wav")
        .format("wav")
        .sampleRate(16000)
        .build());
if (result.isError()) {
  throw new IllegalStateException(result.getCode() + ": " + result.getMessage());
}
System.out.println(result.getText());
```

`recognize()` consumes the complete SSE response and returns an aggregated `AsrRecognizeResult`;
read the complete transcript with `getText()`.

### Streaming recognition results: `asr().recognizeStream()` { #asr-stream }

Pass `AsrRecognizeParams` with complete audio to get `ResponseStream<AsrRecognizeResult>`.
This streams recognition results, not realtime audio input. Frames contain cumulative text.
Replace previous text with the latest non-empty text instead of concatenating full transcripts;
retain usage separately when needed. The service may omit `finish_reason`, and short audio
may yield just one frame. Normal EOF does not require a `stop` marker.

```java
import com.alibaba.dashscope.types.audio.AsrRecognizeParams;
import com.alibaba.dashscope.types.audio.AsrRecognizeResult;
import com.alibaba.dashscope.types.common.ResponseStream;

String text = "";
try (ResponseStream<AsrRecognizeResult> stream = client.audio().asr().recognizeStream(
    AsrRecognizeParams.builder()
        .model("qwen-audio-3.1-asr-flash")
        .audio("speech.wav")
        .format("wav")
        .sampleRate(16000)
        .build())) {
  for (AsrRecognizeResult frame : stream) {
    if (frame.isError()) {
      throw new IllegalStateException(frame.getCode() + ": " + frame.getMessage());
    }
    if (!frame.getText().isEmpty()) {
      text = frame.getText();
    }
  }
}
System.out.println(text);
```

Use `getStatusCode()`, `getRequestId()`, `isError()`, `getCode()`, `getMessage()` and
`getUsage()` to inspect the result envelope. With `raiseOnError(false)`, still check
`isError()`; HTTP 200 alone does not imply success.

### Realtime recognition: `asr().createSession()` { #asr-session }

Use `AsrSessionParams` for realtime input, not the short-audio `AsrRecognizeParams`.
This example receives results through a listener while the sending thread paces audio,
then waits for the receiver after `stop()`:

```java
import com.alibaba.dashscope.resources.audio.AudioPacer;
import com.alibaba.dashscope.resources.audio.RecognitionListener;
import com.alibaba.dashscope.resources.audio.RecognitionSession;
import com.alibaba.dashscope.types.audio.AsrResult;
import com.alibaba.dashscope.types.audio.AsrSessionParams;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

AtomicReference<Throwable> failure = new AtomicReference<>();
AtomicBoolean completed = new AtomicBoolean();
StringBuilder transcript = new StringBuilder();
try (RecognitionSession session = client.audio().asr().createSession(
    AsrSessionParams.builder()
        .model("qwen-audio-3.1-asr-flash-streaming")
        .format("pcm")
        .sampleRate(16000)
        .build())) {
  session.setListener(new RecognitionListener() {
    @Override public void onResult(AsrResult result) {
      if (result.getSentence() != null
          && Boolean.TRUE.equals(result.getSentence().getSentenceEnd())) {
        transcript.append(result.getSentence().getText());
      }
    }
    @Override public void onComplete() { completed.set(true); }
    @Override public void onError(Throwable error) { failure.set(error); }
  });
  session.start();
  long start = System.nanoTime();
  int index = 0;
  for (byte[] frame : AudioPacer.pcmChunks(pcm16k, AudioPacer.bytesPer100ms(16000))) {
    AudioPacer.pace(start, index++);
    session.sendAudioFrame(frame);
  }
  session.stop();
  if (!session.awaitCompletion(Duration.ofSeconds(30))) {
    throw new IllegalStateException("recognition timed out");
  }
  if (failure.get() != null) {
    throw new IllegalStateException("recognition failed", failure.get());
  }
  if (!completed.get()) {
    throw new IllegalStateException("recognition did not finish");
  }
  System.out.println(transcript);
}
```

Alternatively, omit the listener and consume `results()` or `events()` on one receiver
thread. `AsrResult.Sentence.getSentenceEnd()` distinguishes final sentences from partials,
not task completion. `task-finished` is the successful task terminal event; `task-failed`
is mapped to a business exception. Match the model's required `format` and `sampleRate`
to the actual audio.

??? example "Full runnable example: AsrWebsocketRecognize.java (auto-synced)"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/audio/AsrWebsocketRecognize.java"
    ```

### File transcription: `asr().transcribe()` { #asr-transcribe }

Pass audio URLs in `AsrTranscribeParams.fileUrls(...)` to submit and wait for a terminal `Job`:

```java
import com.alibaba.dashscope.resources.jobs.Job;
import com.alibaba.dashscope.types.audio.AsrTranscribeParams;
import java.util.Collections;

Job job = client.audio().asr().transcribe(
    AsrTranscribeParams.builder()
        .model("qwen-audio-3.1-asr-flash-filetrans")
        .fileUrls(Collections.singletonList(audioUrl))
        .build());
if (job.isError() || !job.isSucceeded()) {
  throw new IllegalStateException("transcription did not succeed");
}
String taskId = job.getTaskId();
```

`transcribe()` submits an async task internally and polls until a terminal state; it does
not immediately return a pending task. `fileUrls` must be audio URLs accessible to the
service; unlike short-audio `audio(...)`, it does not upload local files automatically.
Read each file's `transcriptionUrl` from `job.getResults()` and inspect each subtask status.
Download transcription JSON with a separate HTTP client that does not send DashScope
Authorization.

See `AsrJobsTranscribe` for the complete workflow.

### Transcription jobs: `asr().jobs()` { #asr-jobs }

Use `JobsService` to control submission and queries yourself. `create()` accepts a service
path, JSON body and `RequestOptions`; it submits without waiting for completion:

```java
import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.resources.jobs.Job;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

ObjectNode body = new ObjectMapper().createObjectNode();
body.put("model", "qwen-audio-3.1-asr-flash-filetrans");
body.putObject("input").putArray("file_urls").add(audioUrl);
Job submitted = client.audio().asr().jobs().create(
    "/services/audio/asr/transcription", body, RequestOptions.NONE);
if (submitted.isError()) {
  throw new IllegalStateException("transcription submission failed");
}
String taskId = submitted.getTaskId();
```

Call these operations independently as needed; `taskId` identifies a submitted task:

| Operation | Short call | Description |
| --- | --- | --- |
| Fetch | `client.audio().asr().jobs().fetch(taskId, RequestOptions.NONE)` | Read current status and results without waiting |
| Wait | `client.audio().asr().jobs().wait(taskId, RequestOptions.NONE)` | Poll until a terminal `Job`; still check success |
| Cancel | `client.audio().asr().jobs().cancel(taskId, RequestOptions.NONE)` | Request cancellation; the server decides whether it takes effect, with no guarantee for running tasks |
| List | `client.audio().asr().jobs().list(Collections.emptyMap(), RequestOptions.NONE)` | Get a `Page<Job>`; requires `java.util.Collections` |

### Async file transcription: `asyncClient.audio().asr().transcribe()` { #asr-async }

A configured `DashScopeAsyncClient asyncClient` returns `CompletableFuture<Job>` and performs
submission and polling in the background. Register a callback or explicitly wait as below:

```java
import com.alibaba.dashscope.resources.jobs.Job;
import com.alibaba.dashscope.types.audio.AsrTranscribeParams;
import java.util.Collections;
import java.util.concurrent.CompletableFuture;

CompletableFuture<Job> future = asyncClient.audio().asr().transcribe(
    AsrTranscribeParams.builder()
        .model("qwen-audio-3.1-asr-flash-filetrans")
        .fileUrls(Collections.singletonList(audioUrl))
        .build());
Job job = future.get();
if (job.isError() || !job.isSucceeded()) {
  throw new IllegalStateException("transcription did not succeed");
}
```

Async `audio()` supports file transcription and its jobs only; realtime ASR, TTS, Realtime
and Live use the synchronous client.

## Realtime spoken dialog

These three interfaces select a model with `RealtimeParams`, configure it with
`UpdateSessionParams` and return `RealtimeSession`. `connect(...)` completes the handshake;
do not call `session.connect()` again. The short calls show connection and configuration only;
actual workflows must wait for `session.updated`, send audio and consume responses.

### Qwen-Audio dialog { #realtime-qwen }

Use this for realtime spoken question answering. The example disables automatic turn
detection for manual turns, using 16 kHz PCM input and model-specific voice/output settings:

```java
import com.alibaba.dashscope.resources.audio.RealtimeSession;
import com.alibaba.dashscope.types.audio.RealtimeParams;
import com.alibaba.dashscope.types.audio.UpdateSessionParams;
import java.util.Arrays;

try (RealtimeSession session = client.audio().realtime().connect(
    RealtimeParams.builder().model("qwen-audio-3.1-realtime-plus").build())) {
  session.updateSession(UpdateSessionParams.builder()
      .modalities(Arrays.asList("text", "audio"))
      .voice("longanqian_v3.1")
      .inputAudioFormat("pcm")
      .outputAudioFormat("pcm")
      .enableTurnDetection(false)
      .build());
}
```

After uploading audio, call `commit()` and `createResponse()`. Consume `response.done` and
check that `getResponseStatus()` is `completed`. Full workflow:

??? example "Full runnable example: RealtimeQwenAudioDialog.java (auto-synced)"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/audio/RealtimeQwenAudioDialog.java"
    ```

### Omni dialog { #realtime-omni }

Use this for realtime spoken dialog with Omni multimodal models. Configure nested
`AudioFormat` values; this manual-turn example uses 16 kHz PCM input and 24 kHz PCM output:

```java
import com.alibaba.dashscope.resources.audio.RealtimeSession;
import com.alibaba.dashscope.types.audio.RealtimeParams;
import com.alibaba.dashscope.types.audio.UpdateSessionParams;
import java.util.Arrays;

try (RealtimeSession session = client.audio().realtime().connect(
    RealtimeParams.builder().model("qwen3.8-omni-flash-realtime").build())) {
  session.updateSession(UpdateSessionParams.builder()
      .modalities(Arrays.asList("text", "audio"))
      .voice("longanlingxin")
      .inputAudio(UpdateSessionParams.AudioFormat.of("pcm", 16000))
      .outputAudio(UpdateSessionParams.AudioFormat.of("pcm", 24000))
      .enableInputAudioTranscription(false)
      .enableTurnDetection(false)
      .build());
}
```

Append audio, then call `commit()` and `createResponse()` as for Qwen-Audio. Match the voice
to the chosen model.

??? example "Full runnable example: RealtimeOmniDialog.java (auto-synced)"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/audio/RealtimeOmniDialog.java"
    ```

### Live translation { #realtime-translation }

Use this to translate speech as it arrives. `translation` selects the target language and
`speaker_detection` lets the server segment turns. Do not use the manual
`commit()` / `createResponse()` sequence above:

```java
import com.alibaba.dashscope.resources.audio.RealtimeSession;
import com.alibaba.dashscope.types.audio.RealtimeParams;
import com.alibaba.dashscope.types.audio.UpdateSessionParams;
import java.util.Arrays;

try (RealtimeSession session = client.audio().realtime().connect(
    RealtimeParams.builder().model("qwen3.8-livetranslate-flash-realtime").build())) {
  session.updateSession(UpdateSessionParams.builder()
      .modalities(Arrays.asList("text", "audio"))
      .inputAudio(UpdateSessionParams.AudioFormat.of("pcm", 16000))
      .outputAudio(UpdateSessionParams.AudioFormat.of("pcm", 24000))
      .enableTurnDetection(true)
      .turnDetectionType("speaker_detection")
      .translation(UpdateSessionParams.Translation.of("en"))
      .build());
}
```

Keep sending audio and receiving segmented responses. After input ends, call
`endSession(...)` to send `session.finish` and wait for `session.finished`.

??? example "Full runnable example: RealtimeTranslation.java (auto-synced)"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/audio/RealtimeTranslation.java"
    ```

### Send/receive calls and terminal events

Here `session` is a configured `RealtimeSession` and `frame` is a PCM frame paced by audio duration:

| Call | Description |
| --- | --- |
| `session.appendAudio(frame)` | Append audio after `session.updated`; may be called repeatedly |
| `session.commit()` | Submit manual-turn audio for the Qwen-Audio / Omni configurations above |
| `session.createResponse()` | Request a model reply for a manual turn |
| `session.typedEvents()` | One reader consumes `RealtimeEvent` audio, text, usage and errors |
| `session.endSession()` | Live translation only: send business finish and wait for acknowledgment |
| `session.close()` | Close locally; Omni / Qwen-Audio do not support `endSession()` |

`response.done` ends one response, not every session; inspect its response status.
Server `ERROR` frames are ordinary events: handle them in `onEvent` or the iterator, not just
`onError`. Keep one `typedEvents()` iterator across update acknowledgment, upload and response;
do not recreate iterators or consume both views.

## Qwen Live duplex dialog: `live().connect()` { #qwen-live }

Use this for continuous duplex audio and transcription, with a different protocol from Realtime.
`QwenLiveParams` selects the connection and returns `QwenLiveSession`; `QwenLiveSessionConfig`
configures the session and delegation. The connection model and session model are separate:
the example connects with `qwen-audio-3.1-live`, sets `qwen-audio-4.0-realtime-preview` in
`session.update`, and specifies another backend model in RESPONSES delegation to generate
replies. Use the actual names supported by your deployment.

This snippet shows connection and configuration. Wait for `session.updated` before continuous
send/receive; see `QwenLiveDialog` for the complete workflow:

```java
import com.alibaba.dashscope.resources.audio.QwenLiveSession;
import com.alibaba.dashscope.types.audio.QwenLiveParams;
import com.alibaba.dashscope.types.audio.QwenLiveDelegation;
import com.alibaba.dashscope.types.audio.QwenLiveDelegationType;
import com.alibaba.dashscope.types.audio.QwenLiveResponsesConfig;
import com.alibaba.dashscope.types.audio.QwenLiveSessionConfig;
import com.alibaba.dashscope.types.audio.QwenLiveTurnDetection;
import java.util.Collections;

QwenLiveSessionConfig config = QwenLiveSessionConfig.builder()
    .model("qwen-audio-4.0-realtime-preview")
    .instructions("Answer briefly and naturally.")
    .inputAudioFormat("pcm")
    .outputAudioFormat("pcm")
    .turnDetection(QwenLiveTurnDetection.builder().type("duplex").build())
    .delegation(QwenLiveDelegation.builder()
        .type(QwenLiveDelegationType.RESPONSES)
        .responses(QwenLiveResponsesConfig.builder()
            .model("qwen4-max")
            .instructions("Answer the user directly without external tools")
            .tools(Collections.emptyList())
            .build())
        .build())
    .build();
try (QwenLiveSession session = client.audio().live().connect(
    QwenLiveParams.builder().model("qwen-audio-3.1-live").build())) {
  session.updateSession(config);
}
```

1. Connect with `live().connect(QwenLiveParams.builder().model("qwen-audio-3.1-live").build())`.
   For listeners, first call `createSession(...)` and `setListener(...)`, then `connect()`.
2. Call `session.updateSession(config)` and wait for `session.updated` before sending audio.
   Session configuration requires `model` and `delegation`; RESPONSES mode also requires
   `responses`. Omitting `turnDetection` on update clears the deployment default; set it
   explicitly to keep duplex mode.
3. One receiver continuously handles `QwenLiveEvent`, while the sender paces `appendAudio(...)`.
   Duplex mode does not use Realtime's `commit()` / `createResponse()` workflow.
4. Read `getAudio()` on `OUTPUT_AUDIO_DELTA` and `getTranscript()` on input/output transcript
   events. `RESPONSE_EVENT.getEvent()` contains nested delegation events. Handle server
   `ERROR` events explicitly.
5. Determine reply completion from the business protocol and drain the audio. Continuous audio
   or a quiet interval does not mean the reply has finished. Nested `response.completed`
   does not imply audio has drained either; the full example keeps an application-level
   drain grace period. `session.closed` is the session terminal event. Close the session
   afterwards and create a new session for the next conversation.

Endpoint precedence is `QwenLiveParams.url` > explicit client `wsBaseUrl` > the
workspace/region-derived default. An explicit `wsBaseUrl` keeps its path and only gains a
model query parameter if missing. The default endpoint is
`wss://{workspaceId}.{region}.maas.aliyuncs.com/api-ws/v1/realtime`.
Workspace selection checks params, `RequestOptions`, then client config. Creation fails if
neither a workspace nor an explicit endpoint is available.

`close()` sends `session.close`, waits a bounded time for acknowledgment, then closes the
WebSocket. `forceClose()` aborts immediately without a business close request.
`awaitClosed(...)` waits only for server `session.closed`; `isClosed()` can also indicate a
local close or transport failure. Neither replaces a successful-reply check.

??? example "Full runnable example: QwenLiveDialog.java (auto-synced)"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/audio/QwenLiveDialog.java"
    ```

## Listeners, terminal events and connection reuse

| Session | Data callback | Start method |
| --- | --- | --- |
| `RecognitionSession` | `RecognitionListener.onResult(AsrResult)` | `start()` |
| `SynthesisSession` | `SynthesisListener.onAudio(byte[])` / `onEvent(JsonNode)` | `start()` |
| `RealtimeSession` | `RealtimeListener.onEvent(RealtimeEvent)` | `connect()` |
| `QwenLiveSession` | `QwenLiveListener.onEvent(QwenLiveEvent)` | `connect()` |

- Register listeners before the first start/connect; listeners and pull views are mutually
  exclusive. Callbacks for a session run serially on a separate worker. Return promptly
  and never call that session's `awaitCompletion()` from its callback.
- `onConnected(WsConnectionInfo)` indicates a successful handshake, not ASR/TTS `task-started`
  or Realtime/Live `session.updated`.
- `onComplete()` indicates a normal session/task terminal state with data delivered;
  `onError(Throwable)` reports receive, transport or callback failures.
  `awaitCompletion(timeout)` waits only for the worker, callbacks and cleanup; true does not
  prove business success.
- Local `close()` / `forceClose()` does not manufacture `onComplete` / `onError` callbacks;
  an already accepted failure may still be delivered. `RequestOptions.onClose` reports
  physical WebSocket closure, not business completion.
- The SDK pools ASR / TTS connections internally. Create new sessions sequentially on the same
  client; healthy connections can be reused after normal consumption of `task-finished`.
  Do not create `client.wsConnection()` or pass shared connections to sessions explicitly.
  Do not assume reuse after closing an unfinished task, business failure or transport failure.
- Realtime / Live sessions each own a dedicated connection, outside the ASR/TTS task pool.
  ASR, TTS and Live cannot restart after `close()`. Realtime can explicitly reconnect, but
  does not automatically reconnect to recover a business turn.

Connection reuse examples: `AsrConnectionReuse`, `TtsConnectionReuse`.

### Errors and diagnostics

ASR / TTS `task-failed` raises a mapped exception or reaches the listener's `onError`.
Realtime / Live business `ERROR` frames reach `onEvent` / pull readers; the application chooses
how to handle them. `raiseOnError(false)` does not turn WebSocket task errors into successful
results or suppress transport and SDK errors.

ASR / TTS sessions expose `getTaskId()`, `getRequestId()`, `getLastResponse()`, `getUsage()`,
`getFirstPackageDelay()` and `getLastPackageDelay()`; delays remain null until the relevant
events occur. Realtime exposes `getSessionId()`, `getLastResponseId()`, `getFirstAudioDelay()`
and `getFirstTextDelay()`. The last measures the first output-audio transcript text, not
`response.text.delta`. Live exposes `getSessionId()`. `WsConnectionInfo` provides handshake
requestId, connectionId and status code.

Receive waits use the client or `RequestOptions` timeout; choose an appropriate timeout for
long server-VAD silence. `wsPingInterval` can keep connections alive behind NAT/proxies but
does not extend business receive timeouts. The Bailian realtime WebSocket gateway has a
256 KiB single-frame payload limit; include Base64 expansion and JSON overhead instead of
using raw PCM byte size as the final frame size. Log requestId, taskId, sessionId, event types
and byte counts, not keys, Authorization or Base64 audio.

## Voice and hotword management

These operations create, modify or delete server resources, not local sessions. Use each
listed operation independently as needed, rather than executing create/update/delete in
sequence. Resource IDs, voices and passthrough parameters remain model-specific.

### Voice cloning: `voices()` { #voices }

Create a voice from a reference recording. `VoiceCreateParams` supplies the target synthesis
model, ID prefix and recording URL, returning `Voice`. The management model defaults to
`voice-enrollment`; do not put the synthesis model in `model`:

```java
import com.alibaba.dashscope.types.audio.Voice;
import com.alibaba.dashscope.types.audio.VoiceCreateParams;

Voice voice = client.audio().voices().create(
    VoiceCreateParams.builder()
        .targetModel("qwen-audio-3.1-tts-flash")
        .prefix("myclone")
        .url(audioUrl)
        .build());
if (voice.isError()) {
  throw new IllegalStateException("voice cloning failed");
}
String voiceId = voice.getVoiceId();
```

Save `voiceId` and query `get()` until deployment status is `OK`. Pass the ID to
`TtsSynthesizeParams.voice(...)` / `TtsSessionParams.voice(...)` with the same target model.
See `VoiceCloneManage` for the full workflow.

| Operation | Short call | Description / result |
| --- | --- | --- |
| Get | `client.audio().voices().get(voiceId)` | Get details and deployment status as `Voice` |
| List | `client.audio().voices().list("myclone", 0, 10)` | Filter by prefix; pages start at 0; returns `VoiceList` |
| Update | `client.audio().voices().update(voiceId, audioUrl)` | Replace the reference recording; returns `VoiceOperationResult` |
| Delete | `client.audio().voices().delete(voiceId)` | Delete a voice; returns `VoiceOperationResult` |

### Voice design: `voiceDesign()` { #voice-design }

Create a voice from a description and generate a preview. `VoiceDesignCreateParams`
supplies the target model, prefix, voice description and preview text, returning `DesignedVoice`:

```java
import com.alibaba.dashscope.types.audio.DesignedVoice;
import com.alibaba.dashscope.types.audio.VoiceDesignCreateParams;

DesignedVoice designed = client.audio().voiceDesign().create(
    VoiceDesignCreateParams.builder()
        .targetModel("qwen-audio-3.1-tts-flash")
        .prefix("announcer")
        .voicePrompt("A calm, natural announcer with a rich, low voice.")
        .previewText("Hello everyone, welcome to this episode of our program.")
        .build());
if (designed.isError()) {
  throw new IllegalStateException("voice design failed");
}
String voiceId = designed.getVoice();
```

Read preview metadata with `getPreviewAudio()`. The preview is WAV; `response_format` does
not change it to another format. Confirm deployment status with `get()` before using the
ID with its matching target model. This resource has no `update()` operation.

| Operation | Short call | Description / result |
| --- | --- | --- |
| Get | `client.audio().voiceDesign().get(voiceId)` | Get details and deployment status as `DesignedVoice` |
| List | `client.audio().voiceDesign().list("announcer", 0, 10)` | Filter by prefix; pages start at 0; returns `DesignedVoiceList` |
| Delete | `client.audio().voiceDesign().delete(voiceId)` | Delete a designed voice; returns `VoiceOperationResult` |

### ASR vocabularies: `vocabularies()` { #vocabularies }

Create weighted hotwords for an ASR model that supports vocabularies.
`VocabularyCreateParams` supplies the target model, prefix and word list, returning `Vocabulary`:

```java
import com.alibaba.dashscope.types.audio.Vocabulary;
import com.alibaba.dashscope.types.audio.VocabularyCreateParams;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

Map<String, Object> word = new LinkedHashMap<>();
word.put("text", "Alibaba");
word.put("weight", 1.0);
List<Map<String, Object>> words = Collections.singletonList(word);
Vocabulary vocabulary = client.audio().vocabularies().create(
    VocabularyCreateParams.builder()
        .targetModel("paraformer-v2")
        .prefix("myvocab")
        .vocabulary(words)
        .build());
if (vocabulary.isError()) {
  throw new IllegalStateException("vocabulary creation failed");
}
String vocabularyId = vocabulary.getVocabularyId();
```

Use `AsrSessionParams.vocabularyId(vocabularyId)` with a matching recognition model.
Below, `words` is the replacement word list:

| Operation | Short call | Description / result |
| --- | --- | --- |
| Get | `client.audio().vocabularies().get(vocabularyId)` | Get words as `Vocabulary` |
| List | `client.audio().vocabularies().list("myvocab", 0, 10)` | Filter by prefix; pages start at 0; returns `VocabularyList` |
| Update | `client.audio().vocabularies().update(vocabularyId, words)` | Replace the word list; returns `JobStatus` |
| Delete | `client.audio().vocabularies().delete(vocabularyId)` | Delete a vocabulary; returns `JobStatus` |

### Paraformer phrases: `phrases()` { #phrases }

Compile Paraformer hotwords. `PhraseCreateParams` supplies a model and word-to-weight map,
returning `Phrase`:

```java
import com.alibaba.dashscope.types.audio.Phrase;
import com.alibaba.dashscope.types.audio.PhraseCreateParams;
import java.util.Collections;

PhraseCreateParams phraseParams = PhraseCreateParams.builder()
    .model("paraformer-v2")
    .phrases(Collections.<String, Object>singletonMap("Alibaba", 3))
    .build();
Phrase phrase = client.audio().phrases().create(phraseParams);
if (phrase.isError()) {
  throw new IllegalStateException("phrase compilation failed");
}
String phraseId = phrase.getPhraseId();
```

Creation may return while compilation is pending. Check status with `get()` and, after
successful compilation, use `AsrSessionParams.phraseId(phraseId)` or
`AsrTranscribeParams.phraseId(phraseId)`.

| Operation | Short call | Description / result |
| --- | --- | --- |
| Get | `client.audio().phrases().get(phraseId)` | Get compilation status as `Phrase` |
| List | `client.audio().phrases().list(1, 10)` | Pages start at 1; returns `PhraseList` |
| Update | `client.audio().phrases().update(phraseId, phraseParams)` | Recompile the word map; returns `Phrase` |
| Delete | `client.audio().phrases().delete(phraseId)` | Delete compiled output; returns `JobStatus` |

## TingWu (meeting transcription)

Use `client.tingwu()` for TingWu, not Qwen-Audio ASR parameters or job submission.

### Offline transcription: `tingwu().jobs()` { #tingwu-jobs }

Use this for meeting recordings. `create(TingWuJobParams)` returns a submitted `Job` and
`wait()` waits for a terminal state. Here `params` has deployment-specific model, audio URL
and application settings:

```java
import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.resources.jobs.Job;

Job job = client.tingwu().jobs().create(params);
if (job.isError()) throw new IllegalStateException("TingWu submission failed");
Job done = client.tingwu().jobs().wait(job.getTaskId(), RequestOptions.NONE);
if (done.isError() || !done.isSucceeded()) {
  throw new IllegalStateException("TingWu transcription did not succeed");
}
```

??? example "Full runnable example: TingWuJobsCreate.java (auto-synced)"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/audio/TingWuJobsCreate.java"
    ```

### Realtime transcription: `tingwu().realtime()` { #tingwu-realtime }

Use this for live meeting audio. `realtime(TingWuRealtimeParams)` returns a
`TingWuRealtimeSession` that has not started; `model` and `appId` are required.
Here `String tingWuModel` and `String appId` are prepared for your deployment, and
`pcm16k` has the format described in the prerequisites:

```java
import com.alibaba.dashscope.resources.audio.AudioPacer;
import com.alibaba.dashscope.resources.tingwu.TingWuRealtimeSession;
import com.alibaba.dashscope.types.tingwu.TingWuRealtimeParams;
import com.fasterxml.jackson.databind.JsonNode;

try (TingWuRealtimeSession session = client.tingwu().realtime(
    TingWuRealtimeParams.builder()
        .model(tingWuModel)
        .appId(appId)
        .format("pcm")
        .sampleRate(16000)
        .build())) {
  session.start();
  long start = System.nanoTime();
  int index = 0;
  for (byte[] frame : AudioPacer.pcmChunks(pcm16k, AudioPacer.bytesPer100ms(16000))) {
    AudioPacer.pace(start, index++);
    session.sendAudioFrame(frame);
  }
  session.stop();
  for (JsonNode event : session.events()) {
    System.out.println(event.path("header").path("event").asText());
  }
}
```

`start()` waits for `task-started`; `stop()` finishes input without waiting for completion.
`events()` delivers raw events including `header`, ending normally at the `speech-end` action
or `task-finished`. A `task-failed` in either `header` or `payload` raises an exception.
Alternatively, register a `TingWuRealtimeListener` before `start()`; do not also consume the
event view. Local close does not indicate successful transcription, and ordinary ASR model
configuration does not apply.

## Keep exploring

- [Audio API reference](../reference/audio.md) and {{ javadoc("Audio services and sessions", "resources/audio/package-summary.html") }}.
- {{ javadoc("Audio parameters and results", "types/audio/package-summary.html") }}, [Errors and diagnosis](errors.md), [Configuration](configuration.md).
- [Running the examples](../examples.md) and [runnable audio example sources](https://github.com/dashscope/dashscope-sdk-java/tree/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/audio).
