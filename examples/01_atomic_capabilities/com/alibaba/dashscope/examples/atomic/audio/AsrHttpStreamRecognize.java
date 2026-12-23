// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.audio;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.errors.DashScopeException;
import com.alibaba.dashscope.types.audio.AsrRecognizeParams;
import com.alibaba.dashscope.types.audio.AsrRecognizeResult;
import com.alibaba.dashscope.types.common.ResponseStream;
import com.alibaba.dashscope.types.common.Usage;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;

/** Qwen Audio 3.1 HTTP SSE recognition. CLI: {@code <input.wav> [output.txt]}. */
public final class AsrHttpStreamRecognize {
  private static final String MODEL = "qwen-audio-3.1-asr-flash";

  public static void main(String[] args) {
    String requestId = null;
    try {
      String key = System.getenv("DASHSCOPE_API_KEY");
      if (key == null || key.trim().isEmpty()) {
        throw new IllegalArgumentException("DASHSCOPE_API_KEY is required");
      }
      if (args.length < 1 || args.length > 2) {
        throw new IllegalArgumentException(
            "usage: AsrHttpStreamRecognize <input.wav> [output.txt]");
      }
      Path input = Paths.get(args[0]);
      Path output = Paths.get(args.length == 2 ? args[1] : "asr-http-stream.txt");
      AudioCommon.requireNewOutput(output);
      if (AudioCommon.readWav(input, 16000).pcm.length == 0) {
        throw new IllegalArgumentException("empty input");
      }
      String text = "";
      Usage usage = null;
      boolean completed = false;
      try (DashScopeClient client = DashScopeClient.builder().apiKey(key).build();
          ResponseStream<AsrRecognizeResult> stream =
              client
                  .audio()
                  .asr()
                  .recognizeStream(
                      AsrRecognizeParams.builder()
                          .model(MODEL)
                          .audio(input.toString())
                          .format("wav")
                          .sampleRate(16000)
                          .build(),
                      RequestOptions.builder().timeout(Duration.ofSeconds(30)).build())) {
        for (AsrRecognizeResult frame : stream) {
          if (frame.getRequestId() != null) requestId = frame.getRequestId();
          if (frame.isError()) {
            throw new DashScopeException(
                "business error",
                frame.getCode(),
                frame.getStatusCode(),
                requestId,
                null,
                null,
                null);
          }
          // Text is cumulative; usage-only tails must not erase the transcript.
          if (!frame.getText().trim().isEmpty()) text = frame.getText();
          if (frame.getUsage() != null) usage = frame.getUsage();
          if (frame.getFinishReason() != null) {
            if (!"stop".equals(frame.getFinishReason())) {
              throw new IllegalStateException("recognition ended without successful completion");
            }
            completed = true;
          }
        }
      }
      if (!completed || text.trim().isEmpty()) {
        throw new IllegalStateException("recognition did not complete with text");
      }
      AudioCommon.writeText(output, text);
      AudioCommon.writeStats(output, MODEL, requestId, null, usage);
    } catch (Exception error) {
      AudioCommon.logError(error, "ExampleFailed", null, requestId, null);
      System.exit(1);
    }
  }
}
