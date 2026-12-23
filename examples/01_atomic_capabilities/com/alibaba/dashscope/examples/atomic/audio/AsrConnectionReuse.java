// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.audio;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.resources.audio.AudioPacer;
import com.alibaba.dashscope.resources.audio.RecognitionSession;
import com.alibaba.dashscope.types.audio.AsrResult;
import com.alibaba.dashscope.types.audio.AsrSessionParams;
import com.alibaba.dashscope.types.audio.LastResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

public final class AsrConnectionReuse {
  private static final String MODEL = "qwen-audio-3.1-asr-flash-streaming";

  public static void main(String[] args) {
    if (args.length != 2) {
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
      AudioCommon.PcmAudio audio = AudioCommon.readWav(Paths.get(args[0]), 16000);
      if (audio.pcm.length == 0 || audio.pcm.length % 2 != 0) {
        throw new IllegalArgumentException("incomplete PCM input");
      }
      String key = System.getenv("DASHSCOPE_API_KEY");
      if (key == null || key.trim().isEmpty()) {
        System.err.println("code=MISSING_API_KEY");
        System.exit(1);
        return;
      }
      Files.createDirectory(directory);
      try (DashScopeClient client = DashScopeClient.builder().apiKey(key).build()) {
        for (int index = 1; index <= 3; index++) {
          try (RecognitionSession session =
              client
                  .audio()
                  .asr()
                  .createSession(
                      AsrSessionParams.builder()
                          .model(MODEL)
                          .format("pcm")
                          .sampleRate(16000)
                          .build())) {
            session.start();
            long start = System.nanoTime();
            int chunkIndex = 0;
            for (byte[] frame : AudioPacer.pcmChunks(audio.pcm, AudioPacer.bytesPer100ms(16000))) {
              AudioPacer.pace(start, chunkIndex++);
              session.sendAudioFrame(frame);
            }
            session.stop();
            StringBuilder transcript = new StringBuilder();
            for (AsrResult result : session.results()) {
              AsrResult.Sentence sentence = result.getSentence();
              if (sentence != null
                  && sentence.getText() != null
                  && Boolean.TRUE.equals(sentence.getSentenceEnd())) {
                transcript.append(sentence.getText()).append('\n');
              }
            }
            LastResponse terminal = session.getLastResponse();
            if (terminal == null
                || !"task-finished".equals(terminal.getEvent())
                || transcript.toString().trim().isEmpty()) {
              throw new IllegalStateException("incomplete ASR task");
            }
            Path output = directory.resolve(String.format("asr-%02d.txt", index));
            AudioCommon.writeText(output, transcript.toString());
            AudioCommon.writeStats(
                output, MODEL, session.getRequestId(), session.getTaskId(), session.getUsage());
          }
        }
      }
    } catch (Exception error) {
      AudioCommon.logError(
          error,
          error instanceof InterruptedException ? "INTERRUPTED" : "ASR_REUSE_FAILED",
          null,
          null,
          null);
      System.exit(1);
    }
  }
}
