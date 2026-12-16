# Audio (TTS / ASR / Realtime)

`client.audio()` groups the speech resources: `tts()` (synthesis), `asr()` (recognition),
`realtime()` (spoken dialog over WebSocket), plus `voices()`, `vocabularies()`, `phrases()` and
`voiceDesign()`. TingWu meeting transcription lives at `client.tingwu()`. All snippets are
adapted from the runnable
[audio examples](https://github.com/dashscope/dashscope-sdk-java/tree/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/audio).

!!! warning "Under development"
    The `client.audio()` module is still under development; interfaces may change in future
    releases (matching the Javadoc of the `com.alibaba.dashscope.audio` package; `client.tingwu()`
    is not affected). Watch for API changes on this page when upgrading the SDK.

!!! note "Qwen Live is a separate API"
    The 3.x `realtime()` examples below use Omni or Qwen-Audio, not the Qwen Live protocol.
    The dedicated `QwenLiveConversation` API is in `legacy_2x.audio.live` on the 3.x artifact.
    The archived Qwen Live examples use the old 2.x imports; see [migration](../migrating.md) before reusing them.

## Text-to-speech

One-shot HTTP synthesis returns the whole audio as bytes (raw PCM when `format("pcm")`); prefer
the streaming variant for long text:

```java
import com.alibaba.dashscope.types.audio.TtsSynthesizeParams;

byte[] pcm = client.audio().tts().http().synthesize(
    TtsSynthesizeParams.builder()
        .model("qwen-audio-3.1-tts-flash")
        .voice("longanhuan_v3.1")
        .text("Hello from DashScope")
        .format("pcm")          // raw PCM; wrap into WAV yourself if needed
        .sampleRate(24000)
        .build());
```

- `tts().stream(params)` → `ResponseStream<byte[]>` — incremental audio over HTTP.
- `tts().connect(TtsConnectParams)` → `SynthesisSession` — WebSocket synthesis for
  incremental text input.

Examples: `TtsHttpSynthesize`, `TtsHttpStreamSynthesize`, `TtsWebsocketConnect`.

??? example "Full runnable example: TtsHttpSynthesize.java (auto-synced)"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/audio/TtsHttpSynthesize.java"
    ```

## Speech recognition

Realtime recognition opens a `RecognitionSession`: send paced audio frames on one thread while
iterating `results()` on another:

```java
import com.alibaba.dashscope.resources.audio.RecognitionSession;
import com.alibaba.dashscope.types.audio.AsrRecognizeParams;
import com.alibaba.dashscope.types.audio.AsrResult;

RecognitionSession session = client.audio().asr().recognize(
    AsrRecognizeParams.builder()
        .model("qwen-audio-3.1-asr-flash-streaming")
        .format("pcm")
        .sampleRate(16000)
        .build());
try {
  session.start();
  // receiver thread: for (AsrResult r : session.results()) { r.getSentence().getText(); ... }
  for (byte[] frame : pcmChunks) {   // pace ~100 ms of audio per frame
    session.sendAudioFrame(frame);
  }
  session.stop();
} finally {
  session.close();
}
```

`AsrResult.Sentence.getSentenceEnd()` distinguishes final sentences from partials;
`session.getRequestId()` and `getFirstPackageDelay()` support diagnostics (the delay stays null
when nothing was recognized).

For file transcription, `asr().transcribe(AsrTranscribeParams)` submits an async `Job`
(`asr().jobs()` to wait/fetch). Examples: `AsrWebsocketRecognize`, `AsrHttpStreamRecognize`,
`AsrMicrophoneRecognize`, `AsrJobsTranscribe`.

??? example "Full runnable example: AsrWebsocketRecognize.java (auto-synced)"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/audio/AsrWebsocketRecognize.java"
    ```

## Realtime spoken dialog

`realtime().connect(RealtimeParams)` opens a `RealtimeSession` (WebSocket). Configure the
session, append audio, then commit and request a response; a single receiver thread consumes
`events()`:

```java
import com.alibaba.dashscope.resources.audio.RealtimeSession;
import com.alibaba.dashscope.types.audio.RealtimeParams;
import com.alibaba.dashscope.types.audio.UpdateSessionParams;

RealtimeSession session = client.audio().realtime().connect(
    RealtimeParams.builder().model("qwen-audio-3.0-realtime-plus").build());
try {
  session.connect();
  session.updateSession(UpdateSessionParams.builder()
      .modalities(Arrays.asList("text", "audio"))
      .voice("longanqian")
      .inputAudioFormat("pcm")
      .outputAudioFormat("pcm")
      .enableTurnDetection(false)   // manual end-of-turn: commit + createResponse
      .build());
  // receiver thread iterates session.events() (single-use stream)
  session.appendAudio(pcmFrame);
  session.commit();
  session.createResponse();
} finally {
  session.close();
}
```

Examples: `RealtimeQwenAudioDialog` (Qwen-Audio dialect), `RealtimeOmniDialog` (omni),
`RealtimeTranslation` (live translate).

??? example "Full runnable example: RealtimeQwenAudioDialog.java (auto-synced)"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/audio/RealtimeQwenAudioDialog.java"
    ```

## Connection reuse & voice management

- `client.wsConnection()` multiplexes several audio tasks over one WebSocket
  (`AudioConnectionReuse`); pass it to `asr().recognize(params, connection)` /
  `tts().connect(params, connection)`.
- `audio().voices()` manages cloned voices (`VoiceCloneManage`); `vocabularies()` / `phrases()`
  customize recognition; `voiceDesign()` designs voices.
- Behind NAT/proxies, set `wsPingInterval` (20–30 s) to keep WebSockets alive — see
  [Configuration](configuration.md).

## TingWu (meeting transcription)

```java
Job job = client.tingwu().jobs().create(params);   // submit a transcription task
Job done = client.tingwu().jobs().wait(job.getTaskId(), RequestOptions.NONE);
```

Example: `TingWuJobsCreate`.

??? example "Full runnable example: TingWuJobsCreate.java (auto-synced)"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/audio/TingWuJobsCreate.java"
    ```
