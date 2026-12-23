// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.audio;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.resources.audio.SynthesisSession;
import com.alibaba.dashscope.types.audio.LastResponse;
import com.alibaba.dashscope.types.audio.TtsSessionParams;
import java.io.ByteArrayOutputStream;
import java.nio.file.Path;
import java.nio.file.Paths;

/** Qwen Audio 3.1 duplex WebSocket TTS. CLI: {@code <text> <output.wav> [--no-play]}. */
public final class TtsWebsocketConnect {
  private static final String MODEL = "qwen-audio-3.1-tts-flash";
  private static final String VOICE = "longanhuan_v3.1";
  private static final int SAMPLE_RATE = 24000;

  public static void main(String[] args) {
    String requestId = null;
    String taskId = null;
    try {
      String key = System.getenv("DASHSCOPE_API_KEY");
      if (key == null || key.trim().isEmpty()) {
        throw new IllegalArgumentException("DASHSCOPE_API_KEY is required");
      }
      if (args.length < 2
          || args.length > 3
          || (args.length == 3 && !"--no-play".equals(args[2]))
          || args[0].trim().isEmpty()) {
        throw new IllegalArgumentException(
            "usage: TtsWebsocketConnect <text> <output.wav> [--no-play]");
      }
      Path output = Paths.get(args[1]);
      AudioCommon.requireNewOutput(output);
      if (!output.toString().toLowerCase(java.util.Locale.ROOT).endsWith(".wav")) {
        throw new IllegalArgumentException("output must be WAV");
      }
      try (DashScopeClient client = DashScopeClient.builder().apiKey(key).build();
          SynthesisSession session =
              client
                  .audio()
                  .tts()
                  .createSession(
                      TtsSessionParams.builder()
                          .model(MODEL)
                          .voice(VOICE)
                          .format("pcm")
                          .sampleRate(SAMPLE_RATE)
                          .build())) {
        try {
          session.start();
        } finally {
          requestId = session.getRequestId();
          taskId = session.getTaskId();
        }
        session.sendText(args[0]);
        session.stop();
        ByteArrayOutputStream audio = new ByteArrayOutputStream();
        for (byte[] chunk : session.audioChunks()) audio.write(chunk, 0, chunk.length);
        LastResponse terminal = session.getLastResponse();
        requestId = session.getRequestId();
        if (terminal == null || !"task-finished".equals(terminal.getEvent())) {
          throw new IllegalStateException("synthesis did not complete");
        }
        byte[] pcm = audio.toByteArray();
        AudioCommon.writeWav(output, pcm, SAMPLE_RATE);
        AudioCommon.writeStats(output, MODEL, requestId, taskId, session.getUsage());
      }
      if (args.length == 2) AudioCommon.play(output);
    } catch (Exception error) {
      AudioCommon.logError(error, "ExampleFailed", null, requestId, taskId);
      System.exit(1);
    }
  }
}
