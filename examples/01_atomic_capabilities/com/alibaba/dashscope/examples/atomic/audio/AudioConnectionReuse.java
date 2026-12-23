// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.audio;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.resources.audio.SynthesisSession;
import com.alibaba.dashscope.types.audio.LastResponse;
import com.alibaba.dashscope.types.audio.TtsSessionParams;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

public final class AudioConnectionReuse {
  private static final String MODEL = "qwen-audio-3.1-tts-flash";
  private static final String VOICE = "longanhuan_v3.1";

  public static void main(String[] args) {
    if (args.length != 2 || args[0].trim().isEmpty()) {
      System.err.println("code=INVALID_ARGUMENTS");
      System.exit(2);
      return;
    }
    try {
      Path directory = Paths.get(args[1]);
      if (Files.exists(directory)) {
        System.err.println("code=OUTPUT_EXISTS");
        System.exit(2);
        return;
      }
      String key = System.getenv("DASHSCOPE_API_KEY");
      if (key == null || key.trim().isEmpty()) {
        System.err.println("code=MISSING_API_KEY");
        System.exit(1);
        return;
      }
      Files.createDirectory(directory);
      try (DashScopeClient client = DashScopeClient.builder().apiKey(key).build()) {
        for (int index = 1; index <= 5; index++) {
          try (SynthesisSession session =
              client
                  .audio()
                  .tts()
                  .createSession(
                      TtsSessionParams.builder()
                          .model(MODEL)
                          .voice(VOICE)
                          .format("pcm")
                          .sampleRate(24000)
                          .build())) {
            session.start();
            session.sendText("第" + index + "次。" + args[0]);
            session.stop();
            ByteArrayOutputStream pcm = new ByteArrayOutputStream();
            for (byte[] chunk : session.audioChunks()) pcm.write(chunk, 0, chunk.length);
            LastResponse terminal = session.getLastResponse();
            if (terminal == null || !"task-finished".equals(terminal.getEvent())) {
              throw new IllegalStateException("incomplete TTS task");
            }
            Path output = directory.resolve(String.format("tts-%02d.wav", index));
            AudioCommon.writeWav(output, pcm.toByteArray(), 24000);
            AudioCommon.writeStats(
                output, MODEL, session.getRequestId(), session.getTaskId(), session.getUsage());
          }
        }
      }
    } catch (Exception error) {
      AudioCommon.logError(error, "AUDIO_REUSE_FAILED", null, null, null);
      System.exit(1);
    }
  }
}
