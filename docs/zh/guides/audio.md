# 语音（TTS / ASR / 实时）

`client.audio()` 聚合语音资源：`tts()`（合成）、`asr()`（识别）、`realtime()`（WebSocket 语音
对话），以及 `voices()`、`vocabularies()`、`phrases()` 与 `voiceDesign()`。听悟会议转写在
`client.tingwu()`。以下代码均改编自可运行的
[audio 示例](https://github.com/dashscope/dashscope-sdk-java/tree/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/audio)。

!!! warning "开发中"
    `client.audio()` 语音模块仍在开发中，接口可能在后续版本中发生变化（与
    `com.alibaba.dashscope.audio` 包的 Javadoc 说明一致；`client.tingwu()` 不在此列）。
    升级 SDK 时请留意本页涉及的 API 变更。

!!! note "Qwen Live 是独立接口"
    下文 3.x `realtime()` 示例使用 Omni 或 Qwen-Audio，不是 Qwen Live 协议。
    3.x 制品的专用 `QwenLiveConversation` 仍在 `legacy_2x.audio.live`。
    归档示例使用 2.x 的旧 import，复用前先看[迁移指南](../migrating.md)。

## 语音合成

一次性 HTTP 合成返回完整音频字节（`format("pcm")` 时为原始 PCM）；长文本建议用流式变体：

```java
import com.alibaba.dashscope.types.audio.TtsSynthesizeParams;

byte[] pcm = client.audio().tts().http().synthesize(
    TtsSynthesizeParams.builder()
        .model("qwen-audio-3.1-tts-flash")
        .voice("longanhuan_v3.1")
        .text("你好，DashScope")
        .format("pcm")          // 原始 PCM；如需 WAV 请自行封装
        .sampleRate(24000)
        .build());
```

- `tts().stream(params)` → `ResponseStream<byte[]>` —— HTTP 增量音频。
- `tts().connect(TtsConnectParams)` → `SynthesisSession` —— WebSocket 合成，支持增量文本输入。

示例：`TtsHttpSynthesize`、`TtsHttpStreamSynthesize`、`TtsWebsocketConnect`。

??? example "完整可运行示例：TtsHttpSynthesize.java（自动同步）"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/audio/TtsHttpSynthesize.java"
    ```

## 语音识别

实时识别打开一个 `RecognitionSession`：一个线程按节奏发送音频帧，另一个线程遍历 `results()`：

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
  // 接收线程：for (AsrResult r : session.results()) { r.getSentence().getText(); ... }
  for (byte[] frame : pcmChunks) {   // 每帧约 100 ms 音频，按节奏发送
    session.sendAudioFrame(frame);
  }
  session.stop();
} finally {
  session.close();
}
```

`AsrResult.Sentence.getSentenceEnd()` 区分最终句与中间结果；`session.getRequestId()` 与
`getFirstPackageDelay()` 用于诊断（未识别到任何内容时 delay 保持 null）。

文件转写用 `asr().transcribe(AsrTranscribeParams)` 提交异步 `Job`（`asr().jobs()` 等待/查询）。
示例：`AsrWebsocketRecognize`、`AsrHttpStreamRecognize`、`AsrMicrophoneRecognize`、
`AsrJobsTranscribe`。

??? example "完整可运行示例：AsrWebsocketRecognize.java（自动同步）"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/audio/AsrWebsocketRecognize.java"
    ```

## 实时语音对话

`realtime().connect(RealtimeParams)` 打开 `RealtimeSession`（WebSocket）。配置会话、追加音频，
然后 commit 并请求响应；由单个接收线程消费 `events()`：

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
      .enableTurnDetection(false)   // 手动结束回合：commit + createResponse
      .build());
  // 接收线程遍历 session.events()（单次消费流）
  session.appendAudio(pcmFrame);
  session.commit();
  session.createResponse();
} finally {
  session.close();
}
```

示例：`RealtimeQwenAudioDialog`（Qwen-Audio 方言）、`RealtimeOmniDialog`（omni）、
`RealtimeTranslation`（实时翻译）。

??? example "完整可运行示例：RealtimeQwenAudioDialog.java（自动同步）"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/audio/RealtimeQwenAudioDialog.java"
    ```

## 连接复用与声音管理

- `client.wsConnection()` 在一条 WebSocket 上复用多个音频任务（`AudioConnectionReuse`）；
  传入 `asr().recognize(params, connection)` / `tts().connect(params, connection)`。
- `audio().voices()` 管理克隆音色（`VoiceCloneManage`）；`vocabularies()` / `phrases()` 定制
  识别；`voiceDesign()` 设计音色。
- NAT/代理后建议设置 `wsPingInterval`（20–30 s）保持 WebSocket 存活 —— 见[配置](configuration.md)。

## 听悟（会议转写）

```java
Job job = client.tingwu().jobs().create(params);   // 提交转写任务
Job done = client.tingwu().jobs().wait(job.getTaskId(), RequestOptions.NONE);
```

示例：`TingWuJobsCreate`。

??? example "完整可运行示例：TingWuJobsCreate.java（自动同步）"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/audio/TingWuJobsCreate.java"
    ```
