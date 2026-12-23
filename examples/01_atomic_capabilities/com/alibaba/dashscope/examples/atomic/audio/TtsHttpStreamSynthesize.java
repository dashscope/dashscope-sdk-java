// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.audio;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.types.audio.TtsSynthesizeParams;
import com.alibaba.dashscope.types.common.ResponseStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;

/** Qwen Audio 3.1 HTTP byte-stream TTS. CLI: {@code <text> <output.wav> [--no-play]}. */
public final class TtsHttpStreamSynthesize {
  private static final String MODEL = "qwen-audio-3.1-tts-flash";
  private static final String VOICE = "longanhuan_v3.1";
  private static final int SAMPLE_RATE = 24000;

  public static void main(String[] args) {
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
            "usage: TtsHttpStreamSynthesize <text> <output.wav> [--no-play]");
      }
      Path output = Paths.get(args[1]);
      AudioCommon.requireNewOutput(output);
      if (!output.toString().toLowerCase(java.util.Locale.ROOT).endsWith(".wav")) {
        throw new IllegalArgumentException("output must be WAV");
      }
      ByteArrayOutputStream pcm = new ByteArrayOutputStream();
      try (DashScopeClient client = DashScopeClient.builder().apiKey(key).build();
          ResponseStream<byte[]> stream =
              client.audio().tts().stream(
                  TtsSynthesizeParams.builder()
                      .model(MODEL)
                      .voice(VOICE)
                      .text(args[0])
                      .format("pcm")
                      .sampleRate(SAMPLE_RATE)
                      .build(),
                  RequestOptions.builder().timeout(Duration.ofSeconds(30)).build())) {
        for (byte[] chunk : stream) pcm.write(chunk, 0, chunk.length);
      }
      byte[] audio = pcm.toByteArray();
      AudioCommon.writeWav(output, audio, SAMPLE_RATE);
      // The byte-only SDK stream has no request ID or usage carrier.
      AudioCommon.writeStats(output, MODEL, null, null, null);
      if (args.length == 2) AudioCommon.play(output);
    } catch (Exception error) {
      AudioCommon.logError(error, "ExampleFailed", null, null, null);
      System.exit(1);
    }
  }
}
