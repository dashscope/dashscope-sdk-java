# 语音（TTS / ASR / Realtime / Qwen Live）

`client.audio()` 聚合语音合成、识别、实时对话、Qwen Live、音色与热词资源；
听悟会议转写在 `client.tingwu()`。这些接口使用 3.x 的 `resources.audio` 与
`types.audio` 包，不需要使用 `legacy_2x.audio.live`。

## 选择接口

以下按接口分别给出用途、参数、结果和简略调用；完整收发流程见各节的可运行示例。
表中的调用均从 `client.audio()` 开始，听悟与异步转写除外。

| 场景 | 接口 | 返回值 |
| --- | --- | --- |
| [一次性合成](#tts-synthesize) | `tts().synthesizeResult(...)` | `TtsSynthesisResult` |
| [One-shot audio bytes](#tts-synthesize) | `tts().synthesize(...)` | `byte[]` |
| [HTTP 流式合成](#tts-stream) | `tts().stream(...)` | `ResponseStream<byte[]>` |
| [WebSocket 合成](#tts-session) | `tts().createSession(...)` | `SynthesisSession` |
| [短音频识别](#asr-recognize) | `asr().recognize(...)` | `AsrRecognizeResult` |
| [流式识别结果](#asr-stream) | `asr().recognizeStream(...)` | `ResponseStream<AsrRecognizeResult>` |
| [实时识别](#asr-session) | `asr().createSession(...)` | `RecognitionSession` |
| [录音文件转写](#asr-transcribe) | `asr().transcribe(...)` | `Job` |
| [转写任务管理](#asr-jobs) | `asr().jobs()` | `JobsService` |
| [异步文件转写](#asr-async) | `asyncClient.audio().asr().transcribe(...)` | `CompletableFuture<Job>` |
| [Qwen-Audio 对话](#realtime-qwen) | `realtime().connect(...)` | `RealtimeSession` |
| [Omni 对话](#realtime-omni) | `realtime().connect(...)` | `RealtimeSession` |
| [实时翻译](#realtime-translation) | `realtime().connect(...)` | `RealtimeSession` |
| [Qwen Live 双工对话](#qwen-live) | `live().connect(...)` | `QwenLiveSession` |
| [音色复刻](#voices) | `voices()` | `VoicesService` |
| [声音设计](#voice-design) | `voiceDesign()` | `VoiceDesignService` |
| [ASR 热词表](#vocabularies) | `vocabularies()` | `VocabulariesService` |
| [Paraformer 热词](#phrases) | `phrases()` | `PhrasesService` |
| [听悟离线转写](#tingwu-jobs) | `client.tingwu().jobs()` | `TingWuJobsService` |
| [听悟实时转写](#tingwu-realtime) | `client.tingwu().realtime(...)` | `TingWuRealtimeSession` |

上述服务方法也提供带 `RequestOptions` 的重载。需要 Listener 时，Realtime / Live
使用 `createSession(...)`，先注册 Listener，再调用 `session.connect()`。
ASR / TTS 的 `createSession(...)` 不建立连接，由 `session.start()` 启动任务。

### 运行前准备

- 配置 `DASHSCOPE_API_KEY`；使用专属网关时配置 `DASHSCOPE_WORKSPACE` 和对应 region。
  也可通过客户端 builder 配置，见[配置指南](configuration.md)。不要把 Key 写入代码或日志。
- 模型名称、音色、音频格式和采样率必须与部署匹配；下文使用的模型不是全部可用模型清单。
- 以下片段假设已有一个可复用的 `DashScopeClient client`，应用退出时关闭它。
  `pcm16k` 是预先准备的 16 kHz、单声道、PCM16 小端音频 `byte[]`，不包含 WAV 文件头；
  `audioUrl` 是服务端可访问的完整音频 HTTPS 地址。示例输出为 PCM 时，需要自行封装 WAV。
- 实时输入按音频时长发送；`AudioPacer.bytesPer100ms(16000)` 为 3200 字节，
  最后一帧可以不足 100 ms。不要把 PCM 格式、帧长或模型权限当作 SDK 自动转换的能力。

## 语音合成

### 一次性合成：`tts().synthesizeResult()` { #tts-synthesize }

`synthesize(...)` and its `RequestOptions` overload retain the 3.0.x `byte[]` return type
for SSE audio. The public `tts().http()` service retains the same byte-array overloads for
already-compiled callers. Use the additive `synthesizeResult(...)` API when you need metadata
or a JSON audio-download result.

一次性合成返回 `TtsSynthesisResult`，不是 `byte[]`。SSE 音频聚合在 `getAudioData()`；
服务端返回 JSON 下载结果时读取 `getUrl()`、`getId()`、`getExpiresAt()`。
用 `hasAudioData()` / `hasAudioUrl()` 区分，`getRequestId()` 和 `getUsage()` 用于诊断与用量统计。

```java
import com.alibaba.dashscope.types.audio.TtsSynthesisResult;
import com.alibaba.dashscope.types.audio.TtsSynthesizeParams;

TtsSynthesisResult result = client.audio().tts().synthesizeResult(
    TtsSynthesizeParams.builder()
        .model("qwen-audio-3.1-tts-flash")
        .voice("longanhuan_v3.1")
        .text("你好，DashScope")
        .format("pcm")
        .sampleRate(24000)
        .build());
byte[] pcm = result.getAudioData();
String downloadUrl = result.getUrl();
```

`voice` 是服务端必填项，且必须属于所选模型支持的音色。
`format("pcm")` 返回原始 PCM，不会自动生成 WAV 文件头。
一次性调用把完整音频保存在内存中。

### HTTP 流式合成：`tts().stream()` { #tts-stream }

使用相同的 `TtsSynthesizeParams`，逐块返回音频字节，适合边生成边播放或写入文件：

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
            .text("你好，DashScope")
            .format("pcm")
            .sampleRate(24000)
            .build())) {
  for (byte[] chunk : stream) {
    output.write(chunk);
  }
}
```

流式接口只交付音频字节，不包含 requestId 或 usage 结果对象；仅含用量的帧不会作为音频交付。
它要求 SSE 音频响应；返回下载地址的 JSON 形式应使用 `synthesizeResult()`。
业务错误会抛异常并停止交付，即使客户端设置 `raiseOnError(false)` 也不例外。

??? example "完整可运行示例：TtsHttpSynthesize.java（自动同步）"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/audio/TtsHttpSynthesize.java"
    ```

### WebSocket 合成：`tts().createSession()` { #tts-session }

用 `TtsSessionParams` 创建会话，`start()` 等待 `task-started`，可以多次发送文本，
`stop()` 发送 `finish-task`。继续消费音频直到任务结束，不能把发送完文本视为合成完成。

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
  session.sendText("你好，");
  session.sendText("DashScope。");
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

`audioChunks()` 与 `events()` 是互斥的单次消费视图；需要同时接收音频和事件时，
使用 `SynthesisListener.onAudio(...)` / `onEvent(...)`，不要创建两个 pull 接收线程。
示例：`TtsWebsocketConnect`、`TtsConnectionReuse`。

## 语音识别

### 短音频识别：`asr().recognize()` { #asr-recognize }

`AsrRecognizeParams.audio(...)` 接受 HTTPS 地址或本地文件路径；本地文件由 SDK 上传后请求识别。
`oss://` 仅用于 SDK 上传返回的引用，不表示支持任意 OSS 对象路径。
Qwen-Audio-ASR 请求应显式提供 `format` 和 `sampleRate`；它们由服务端要求，builder 不代为补齐。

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

`recognize()` 消费完整 SSE 响应后返回聚合的 `AsrRecognizeResult`，通过 `getText()` 读取全文。

### 流式识别结果：`asr().recognizeStream()` { #asr-stream }

参数仍为 `AsrRecognizeParams`，输入完整音频，返回 `ResponseStream<AsrRecognizeResult>`；
它是识别结果流，不是实时音频输入接口。逐帧文本为累积全文，不要重复拼接；
用最新非空文本替换，并单独保留需要的 usage。
服务端可能不返回 `finish_reason`，短音频也可能只有一帧；正常 EOF 不要求出现 `stop` 标记。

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

`getStatusCode()`、`getRequestId()`、`isError()`、`getCode()`、`getMessage()` 和 `getUsage()`
可用于检查结果信封。使用 `raiseOnError(false)` 时仍必须检查 `isError()`，不能仅判断 HTTP 200。

### 实时识别：`asr().createSession()` { #asr-session }

实时输入改用 `AsrSessionParams`，不是短音频的 `AsrRecognizeParams`。
下面用 Listener 接收结果，发送线程按节奏输入音频，并在 `stop()` 后等待接收结束：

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

也可不注册 Listener，由单个接收线程遍历 `results()` 或 `events()`。
`AsrResult.Sentence.getSentenceEnd()` 区分最终句和中间结果，不等于整项任务完成；
任务成功终态是 `task-finished`，`task-failed` 会映射为业务异常。
模型所需的 `format`、`sampleRate` 必须与实际音频一致。

??? example "完整可运行示例：AsrWebsocketRecognize.java（自动同步）"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/audio/AsrWebsocketRecognize.java"
    ```

### 录音文件转写：`asr().transcribe()` { #asr-transcribe }

用 `AsrTranscribeParams.fileUrls(...)` 指定音频文件地址，提交并等待转写任务终态，返回 `Job`：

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

`transcribe()` 内部提交异步任务并轮询到终态，不是立即返回待处理任务。
`fileUrls` 使用服务端可访问的音频地址，不会像短音频 `audio(...)` 那样自动上传本地文件。
从 `job.getResults()` 读取各文件的 `transcriptionUrl`，并检查各子任务状态；下载转写 JSON
应使用不携带 DashScope Authorization 的独立 HTTP 客户端。

完整流程见 `AsrJobsTranscribe`。

### 转写任务管理：`asr().jobs()` { #asr-jobs }

需要自行控制提交和查询时使用 `JobsService`。`create()` 接受服务路径、JSON 请求体与
`RequestOptions`，只提交任务，不等待完成：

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

以下操作按需独立调用，`taskId` 为已提交的任务 ID：

| 操作 | 简略调用 | 说明 |
| --- | --- | --- |
| 查询 | `client.audio().asr().jobs().fetch(taskId, RequestOptions.NONE)` | 查询当前任务状态与结果，不等待终态 |
| 等待 | `client.audio().asr().jobs().wait(taskId, RequestOptions.NONE)` | 轮询至终态，返回 `Job`；仍需检查是否成功 |
| 取消 | `client.audio().asr().jobs().cancel(taskId, RequestOptions.NONE)` | 申请取消；由服务端状态决定是否生效，不保证取消已运行任务 |
| 列表 | `client.audio().asr().jobs().list(Collections.emptyMap(), RequestOptions.NONE)` | 查询任务分页，返回 `Page<Job>`；需要 `java.util.Collections` |

### 异步文件转写：`asyncClient.audio().asr().transcribe()` { #asr-async }

已配置的 `DashScopeAsyncClient asyncClient` 返回 `CompletableFuture<Job>`；
后台完成提交与轮询，应用可注册回调或像下例显式等待：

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

异步 `audio()` 只支持文件转写及其 jobs 操作；实时 ASR、TTS、Realtime 和 Live 使用同步客户端。

## 实时语音对话（Realtime）

以下三个接口使用 `RealtimeParams` 选择连接模型，使用 `UpdateSessionParams` 配置会话，
返回 `RealtimeSession`。`connect(...)` 已完成握手，不要再次 `session.connect()`。
简略调用只展示连接与配置；实际收发还需等待 `session.updated`、发送音频并消费响应。

### Qwen-Audio 对话 { #realtime-qwen }

用于实时语音问答；下例关闭自动回合检测，采用手动回合。输入为 16 kHz PCM，
音色与输出格式按模型配置：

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

发送音频后调用 `commit()` 与 `createResponse()`，消费到 `response.done` 并检查
`getResponseStatus()` 为 `completed`。完整流程：

??? example "完整可运行示例：RealtimeQwenAudioDialog.java（自动同步）"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/audio/RealtimeQwenAudioDialog.java"
    ```

### Omni 对话 { #realtime-omni }

用于 Omni 多模态模型的实时语音对话。音频配置采用嵌套的 `AudioFormat`，
下例输入 16 kHz PCM、输出 24 kHz PCM，并采用手动回合：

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

收发流程同样为追加音频、`commit()`、`createResponse()`；音色和模型必须配套。

??? example "完整可运行示例：RealtimeOmniDialog.java（自动同步）"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/audio/RealtimeOmniDialog.java"
    ```

### 实时翻译 { #realtime-translation }

用于边说边翻译；`translation` 指定目标语言，`speaker_detection` 由服务端划分回合，
不要套用上面的手动 `commit()` / `createResponse()` 流程：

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

持续发送音频并接收分段响应；结束输入后调用 `endSession(...)`，发送 `session.finish`
并等待 `session.finished`。

??? example "完整可运行示例：RealtimeTranslation.java（自动同步）"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/audio/RealtimeTranslation.java"
    ```

### 收发调用与终态

以下调用中的 `session` 是已配置的 `RealtimeSession`，`frame` 是按音频时长发送的 PCM 帧：

| 调用 | 说明 |
| --- | --- |
| `session.appendAudio(frame)` | 等待 `session.updated` 后追加音频，可多次调用 |
| `session.commit()` | 提交手动回合的输入音频，适用于上面的 Qwen-Audio / Omni 配置 |
| `session.createResponse()` | 为手动回合请求模型回答 |
| `session.typedEvents()` | 单个接收端消费 `RealtimeEvent`，读取音频、文本、usage 与错误事件 |
| `session.endSession()` | 仅实时翻译支持，发送业务结束并等待确认 |
| `session.close()` | 关闭本地会话；Omni / Qwen-Audio 不支持 `endSession()` |

`response.done` 是单轮终态，不是通用会话终态；仍需检查 response status。
服务端 `ERROR` 作为普通事件交付，必须在 `onEvent` 或迭代中处理，不能只依赖 `onError`。
同一个 `typedEvents()` 迭代器贯穿配置确认、音频上传与响应阶段；不要反复创建迭代器或同时消费两种视图。

## Qwen Live 双工对话：`live().connect()` { #qwen-live }

用于持续收发音频与转写的双工对话，协议不同于上面的 Realtime。
`QwenLiveParams` 指定连接，返回 `QwenLiveSession`；`QwenLiveSessionConfig` 配置会话与 delegation。
连接模型与会话模型是不同字段：示例连接 `qwen-audio-3.1-live`，
`session.update` 配置 `qwen-audio-4.0-realtime-preview`，RESPONSES delegation
再指定生成回答的后端模型；实际名称以部署为准。

以下展示连接与配置；等待 `session.updated` 后再持续收发音频，完整流程见 `QwenLiveDialog`：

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
    .instructions("用简洁自然的中文回答。")
    .inputAudioFormat("pcm")
    .outputAudioFormat("pcm")
    .turnDetection(QwenLiveTurnDetection.builder().type("duplex").build())
    .delegation(QwenLiveDelegation.builder()
        .type(QwenLiveDelegationType.RESPONSES)
        .responses(QwenLiveResponsesConfig.builder()
            .model("qwen4-max")
            .instructions("直接回答用户问题，不使用外部工具")
            .tools(Collections.emptyList())
            .build())
        .build())
    .build();
try (QwenLiveSession session = client.audio().live().connect(
    QwenLiveParams.builder().model("qwen-audio-3.1-live").build())) {
  session.updateSession(config);
}
```

1. 用 `live().connect(QwenLiveParams.builder().model("qwen-audio-3.1-live").build())`
   连接；需要 Listener 时先 `createSession(...)`、`setListener(...)`，再 `connect()`。
2. 调用 `session.updateSession(config)`，等待 `session.updated` 后发送音频。
   `model` 与 `delegation` 是会话配置必填项；RESPONSES 模式还要求 `responses`。
   更新时省略 `turnDetection` 会清除部署默认值，需要 duplex 时显式设置。
3. 一个接收端持续处理 `QwenLiveEvent`，发送端按节奏 `appendAudio(...)`。
   duplex 模式不套用 Realtime 的 `commit()` / `createResponse()` 流程。
4. 从 `OUTPUT_AUDIO_DELTA` 读取 `getAudio()`，从输入/输出转写事件读取 `getTranscript()`；
   `RESPONSE_EVENT.getEvent()` 为嵌套 delegation 事件。服务端 `ERROR` 必须显式处理。
5. 按业务协议判断回答完成并排空音频；持续收到音频或一段静默都不代表回答已结束。
   嵌套 `response.completed` 也不表示输出音频已经排空，完整示例保留应用层排空宽限期。
   会话终态是 `session.closed`；最后关闭会话，下一次对话创建新会话。

地址优先级为 `QwenLiveParams.url` > 显式客户端 `wsBaseUrl` > workspace/region 默认地址。
显式 `wsBaseUrl` 保留路径，只在缺少 model 查询参数时补上；默认地址为
`wss://{workspaceId}.{region}.maas.aliyuncs.com/api-ws/v1/realtime`。
workspace 按 params、RequestOptions、客户端配置取值；既无 workspace 又无显式地址时创建失败。

`close()` 发送 `session.close`，在有限时间内等待关闭确认后关闭 WebSocket；
`forceClose()` 立即中断，不发送业务关闭请求。
`awaitClosed(...)` 只等待服务端 `session.closed`，`isClosed()` 也可能表示本地关闭或传输失败，
二者都不能替代对回答成功的判断。

??? example "完整可运行示例：QwenLiveDialog.java（自动同步）"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/audio/QwenLiveDialog.java"
    ```

## Listener、终态与连接复用

| 会话 | 数据回调 | 启动方式 |
| --- | --- | --- |
| `RecognitionSession` | `RecognitionListener.onResult(AsrResult)` | `start()` |
| `SynthesisSession` | `SynthesisListener.onAudio(byte[])` / `onEvent(JsonNode)` | `start()` |
| `RealtimeSession` | `RealtimeListener.onEvent(RealtimeEvent)` | `connect()` |
| `QwenLiveSession` | `QwenLiveListener.onEvent(QwenLiveEvent)` | `connect()` |

- Listener 在首次启动/连接前注册，与 pull 视图互斥；同一会话的回调在独立 worker 上串行交付。
  回调应快速返回，不要在回调中等待该会话的 `awaitCompletion()`。
- `onConnected(WsConnectionInfo)` 表示握手成功，不等于 ASR/TTS 的 `task-started`
  或 Realtime/Live 的 `session.updated`。
- `onComplete()` 表示正常的会话/任务终态且数据已交付；`onError(Throwable)` 表示接收、传输或回调失败。
  `awaitCompletion(timeout)` 只等待 worker、回调和清理结束，返回 true 不等于业务成功。
- 主动 `close()` / `forceClose()` 不制造 `onComplete` / `onError`；此前已发生的错误仍可能交付。
  `RequestOptions.onClose` 是物理 WebSocket 关闭通知，不是业务完成回调。
- ASR / TTS 的连接由 SDK 内部池管理。同一客户端顺序创建新会话，正常消费到 `task-finished`
  后健康连接可以复用；不要显式创建 `client.wsConnection()` 或向会话传入共享连接。
  未完成就关闭、业务失败或连接异常时，不应假定该连接仍可复用。
- Realtime / Live 各会话独占连接，不使用 ASR/TTS 任务连接池。
  ASR、TTS、Live 在 `close()` 后不可重启；Realtime 可以显式重新连接，但不会自动重连恢复业务回合。

连接复用示例：`AsrConnectionReuse`、`TtsConnectionReuse`。

### 错误与诊断

ASR / TTS 的 `task-failed` 会抛映射异常或进入 Listener 的 `onError`；
Realtime / Live 的业务 `ERROR` 帧交付给 `onEvent` / pull 接收端，处理策略由应用决定。
`raiseOnError(false)` 不会让 WebSocket 任务错误变成成功结果，也不会抑制传输或 SDK 错误。

ASR / TTS 会话可读取 `getTaskId()`、`getRequestId()`、`getLastResponse()`、`getUsage()`、
`getFirstPackageDelay()` 与 `getLastPackageDelay()`；延迟在对应事件尚未发生时为 null。
Realtime 可读取 `getSessionId()`、`getLastResponseId()`、`getFirstAudioDelay()`、`getFirstTextDelay()`；
后者统计输出音频转写的首个文本，不包含 `response.text.delta`。
Live 可读取 `getSessionId()`。握手信息可从 `WsConnectionInfo` 获取 requestId、connectionId 与状态码。

接收等待受客户端或 RequestOptions 的 timeout 限制，长时间 VAD 静默应显式设置适当的超时。
NAT/代理场景可设置 `wsPingInterval` 保活，但它不延长业务接收超时。
百炼实时 WebSocket 网关存在单帧 256 KiB 负载限制；Base64 音频还需计入 JSON 和编码开销，
不要把原始 PCM 的字节数当作最终帧大小。
诊断日志保留 requestId、taskId、sessionId、事件类型和字节数，不记录 Key、Authorization 或 Base64 音频。

## 音色与热词管理

以下管理操作会创建、修改或删除服务端资源，不属于本地会话清理。
各表中的操作按需独立执行，不要将创建、更新与删除作为一组连续调用。
资源 ID、音色与透传参数是否受支持，由所选模型协议决定。

### 音色复刻：`voices()` { #voices }

从参考录音创建音色。`VoiceCreateParams` 指定目标合成模型、ID 前缀与录音 URL，
返回 `Voice`；管理模型默认 `voice-enrollment`，不要把合成模型填入 `model`：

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

保存 `voiceId`，通过 `get()` 查询部署状态为 `OK` 后，将 ID 传入同一目标模型的
`TtsSynthesizeParams.voice(...)` / `TtsSessionParams.voice(...)`。完整流程见 `VoiceCloneManage`。

| 操作 | 简略调用 | 说明 / 返回值 |
| --- | --- | --- |
| 查询 | `client.audio().voices().get(voiceId)` | 查询音色详情与部署状态，返回 `Voice` |
| 列表 | `client.audio().voices().list("myclone", 0, 10)` | 按前缀分页查询，页码从 0 开始，返回 `VoiceList` |
| 更新 | `client.audio().voices().update(voiceId, audioUrl)` | 使用新参考录音更新音色，返回 `VoiceOperationResult` |
| 删除 | `client.audio().voices().delete(voiceId)` | 删除指定音色，返回 `VoiceOperationResult` |

### 声音设计：`voiceDesign()` { #voice-design }

从音色描述创建音色并生成预览。`VoiceDesignCreateParams` 指定目标模型、前缀、
音色描述和预览文本，返回 `DesignedVoice`：

```java
import com.alibaba.dashscope.types.audio.DesignedVoice;
import com.alibaba.dashscope.types.audio.VoiceDesignCreateParams;

DesignedVoice designed = client.audio().voiceDesign().create(
    VoiceDesignCreateParams.builder()
        .targetModel("qwen-audio-3.1-tts-flash")
        .prefix("announcer")
        .voicePrompt("沉稳自然的播音员，音色低沉浑厚。")
        .previewText("各位听众朋友们大家好，欢迎收听本期节目。")
        .build());
if (designed.isError()) {
  throw new IllegalStateException("voice design failed");
}
String voiceId = designed.getVoice();
```

`getPreviewAudio()` 读取预览音频信息；预览为 WAV，不因 `response_format` 改为其他格式。
通过 `get()` 确认部署状态后，在匹配的目标模型上使用音色 ID。此资源不提供 `update()`。

| 操作 | 简略调用 | 说明 / 返回值 |
| --- | --- | --- |
| 查询 | `client.audio().voiceDesign().get(voiceId)` | 查询详情与部署状态，返回 `DesignedVoice` |
| 列表 | `client.audio().voiceDesign().list("announcer", 0, 10)` | 按前缀分页查询，页码从 0 开始，返回 `DesignedVoiceList` |
| 删除 | `client.audio().voiceDesign().delete(voiceId)` | 删除设计音色，返回 `VoiceOperationResult` |

### ASR 热词表：`vocabularies()` { #vocabularies }

为支持热词表的 ASR 模型创建词条及权重。`VocabularyCreateParams` 指定目标模型、
前缀与词条列表，返回 `Vocabulary`：

```java
import com.alibaba.dashscope.types.audio.Vocabulary;
import com.alibaba.dashscope.types.audio.VocabularyCreateParams;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

Map<String, Object> word = new LinkedHashMap<>();
word.put("text", "阿里巴巴");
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

在匹配的识别模型上通过 `AsrSessionParams.vocabularyId(vocabularyId)` 使用热词表。
以下 `words` 是需要替换的词条列表：

| 操作 | 简略调用 | 说明 / 返回值 |
| --- | --- | --- |
| 查询 | `client.audio().vocabularies().get(vocabularyId)` | 查询词条，返回 `Vocabulary` |
| 列表 | `client.audio().vocabularies().list("myvocab", 0, 10)` | 按前缀分页查询，页码从 0 开始，返回 `VocabularyList` |
| 更新 | `client.audio().vocabularies().update(vocabularyId, words)` | 替换词条列表，返回 `JobStatus` |
| 删除 | `client.audio().vocabularies().delete(vocabularyId)` | 删除热词表，返回 `JobStatus` |

### Paraformer 热词：`phrases()` { #phrases }

编译 Paraformer 热词。`PhraseCreateParams` 指定模型与“词语 → 权重”映射，返回 `Phrase`：

```java
import com.alibaba.dashscope.types.audio.Phrase;
import com.alibaba.dashscope.types.audio.PhraseCreateParams;
import java.util.Collections;

PhraseCreateParams phraseParams = PhraseCreateParams.builder()
    .model("paraformer-v2")
    .phrases(Collections.<String, Object>singletonMap("阿里巴巴", 3))
    .build();
Phrase phrase = client.audio().phrases().create(phraseParams);
if (phrase.isError()) {
  throw new IllegalStateException("phrase compilation failed");
}
String phraseId = phrase.getPhraseId();
```

创建结果可能仍在编译，使用 `get()` 检查状态；编译成功后通过
`AsrSessionParams.phraseId(phraseId)` 或 `AsrTranscribeParams.phraseId(phraseId)` 使用。

| 操作 | 简略调用 | 说明 / 返回值 |
| --- | --- | --- |
| 查询 | `client.audio().phrases().get(phraseId)` | 查询编译状态，返回 `Phrase` |
| 列表 | `client.audio().phrases().list(1, 10)` | 页码从 1 开始，返回 `PhraseList` |
| 更新 | `client.audio().phrases().update(phraseId, phraseParams)` | 重新编译词表，返回 `Phrase` |
| 删除 | `client.audio().phrases().delete(phraseId)` | 删除编译产物，返回 `JobStatus` |

## 听悟（会议转写）

听悟使用 `client.tingwu()`，不与 Qwen-Audio ASR 的请求参数或任务入口混用。

### 离线转写：`tingwu().jobs()` { #tingwu-jobs }

用于录音文件的会议转写。`create(TingWuJobParams)` 返回已提交的 `Job`，
`wait()` 等待终态；下例的 `params` 已按部署配置模型、音频地址和应用参数：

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

??? example "完整可运行示例：TingWuJobsCreate.java（自动同步）"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/audio/TingWuJobsCreate.java"
    ```

### 实时转写：`tingwu().realtime()` { #tingwu-realtime }

用于实时会议音频。`realtime(TingWuRealtimeParams)` 返回尚未启动的
`TingWuRealtimeSession`；`model` 和 `appId` 必填。下例的 `String tingWuModel` 与
`String appId` 已按部署准备，`pcm16k` 的格式见运行前准备：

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

`start()` 等待 `task-started`；`stop()` 发送结束输入，但不等待任务完成。
`events()` 交付含 `header` 的原始事件，正常业务终态为 `speech-end` action 或
`task-finished`，`header` 或 `payload` 中的 `task-failed` 均抛出异常。
也可在 `start()` 前注册 `TingWuRealtimeListener`，不能同时消费事件视图；
不要把本地关闭当作转写成功，也不要复用普通 ASR 的模型配置。

## 继续阅读

- [语音 API 参考](../reference/audio.md)与 {{ javadoc("语音服务与会话", "resources/audio/package-summary.html") }}。
- {{ javadoc("语音参数与结果", "types/audio/package-summary.html") }}、[错误与诊断](errors.md)、[配置](configuration.md)。
- [示例运行指南](../examples.md)与[可运行的语音示例源码](https://github.com/dashscope/dashscope-sdk-java/tree/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/audio)。
