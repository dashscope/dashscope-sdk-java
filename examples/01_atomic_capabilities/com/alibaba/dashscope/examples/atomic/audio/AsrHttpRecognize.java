// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.audio;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.errors.DashScopeException;
import com.alibaba.dashscope.types.audio.AsrRecognizeParams;
import com.alibaba.dashscope.types.audio.AsrRecognizeResult;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;

/** Qwen Audio 3.1 HTTP recognition. CLI: {@code <input.wav> [output.txt]}. */
public final class AsrHttpRecognize {
  private static final String MODEL = "qwen-audio-3.1-asr-flash";

  public static void main(String[] args) {
    String requestId = null;
    try {
      String key = System.getenv("DASHSCOPE_API_KEY");
      if (key == null || key.trim().isEmpty()) {
        throw new IllegalArgumentException("DASHSCOPE_API_KEY is required");
      }
      if (args.length < 1 || args.length > 2) {
        throw new IllegalArgumentException("usage: AsrHttpRecognize <input.wav> [output.txt]");
      }
      Path input = Paths.get(args[0]);
      Path output = Paths.get(args.length == 2 ? args[1] : "asr-http.txt");
      AudioCommon.requireNewOutput(output);
      if (AudioCommon.readWav(input, 16000).pcm.length == 0) {
        throw new IllegalArgumentException("empty input");
      }
      try (DashScopeClient client = DashScopeClient.builder().apiKey(key).build()) {
        AsrRecognizeResult result =
            client
                .audio()
                .asr()
                .recognize(
                    AsrRecognizeParams.builder()
                        .model(MODEL)
                        .audio(input.toString())
                        .format("wav")
                        .sampleRate(16000)
                        .build(),
                    RequestOptions.builder().timeout(Duration.ofSeconds(30)).build());
        requestId = result.getRequestId();
        if (result.isError()) {
          throw new DashScopeException(
              "business error",
              result.getCode(),
              result.getStatusCode(),
              requestId,
              null,
              null,
              null);
        }
        if (!"stop".equals(result.getFinishReason()) || result.getText().trim().isEmpty()) {
          throw new IllegalStateException("recognition did not complete with text");
        }
        AudioCommon.writeText(output, result.getText());
        AudioCommon.writeStats(output, MODEL, requestId, null, result.getUsage());
      }
    } catch (Exception error) {
      AudioCommon.logError(error, "ExampleFailed", null, requestId, null);
      System.exit(1);
    }
  }
}
