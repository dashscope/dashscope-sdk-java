// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.audio;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.types.audio.TtsSynthesisResult;
import com.alibaba.dashscope.types.audio.TtsSynthesizeParams;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;

/** Qwen Audio 3.1 HTTP TTS. CLI: {@code <text> <output.wav> [--no-play]}. */
public final class TtsHttpSynthesize {
  private static final String MODEL = "qwen-audio-3.1-tts-flash";
  private static final String VOICE = "longanhuan_v3.1";
  private static final int SAMPLE_RATE = 24000;

  public static void main(String[] args) {
    String requestId = null;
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
            "usage: TtsHttpSynthesize <text> <output.wav> [--no-play]");
      }
      Path output = Paths.get(args[1]);
      AudioCommon.requireNewOutput(output);
      if (!output.toString().toLowerCase(java.util.Locale.ROOT).endsWith(".wav")) {
        throw new IllegalArgumentException("output must be WAV");
      }
      try (DashScopeClient client = DashScopeClient.builder().apiKey(key).build()) {
        TtsSynthesisResult result =
            client
                .audio()
                .tts()
                .synthesizeResult(
                    TtsSynthesizeParams.builder()
                        .model(MODEL)
                        .voice(VOICE)
                        .text(args[0])
                        .format("pcm")
                        .sampleRate(SAMPLE_RATE)
                        .build(),
                    RequestOptions.builder().timeout(Duration.ofSeconds(30)).build());
        requestId = result.getRequestId();
        if (!"stop".equals(result.getFinishReason()) || !result.hasAudioData()) {
          throw new IllegalStateException("synthesis did not complete with audio bytes");
        }
        byte[] pcm = result.getAudioData();
        AudioCommon.writeWav(output, pcm, SAMPLE_RATE);
        AudioCommon.writeStats(output, MODEL, requestId, null, result.getUsage());
      }
      if (args.length == 2) AudioCommon.play(output);
    } catch (Exception error) {
      AudioCommon.logError(error, "ExampleFailed", null, requestId, null);
      System.exit(1);
    }
  }
}
