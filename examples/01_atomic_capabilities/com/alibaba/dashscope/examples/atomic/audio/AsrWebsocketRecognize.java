// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.audio;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.resources.audio.AudioPacer;
import com.alibaba.dashscope.resources.audio.RecognitionSession;
import com.alibaba.dashscope.types.audio.AsrResult;
import com.alibaba.dashscope.types.audio.AsrSessionParams;
import com.alibaba.dashscope.types.audio.LastResponse;
import java.nio.file.Path;
import java.nio.file.Paths;

/** Qwen Audio 3.1 ASR over WebSocket. CLI: {@code <input.wav> [output.txt]}. */
public final class AsrWebsocketRecognize {
  private static final String MODEL = "qwen-audio-3.1-asr-flash-streaming";

  public static void main(String[] args) {
    String requestId = null;
    String taskId = null;
    try {
      String key = System.getenv("DASHSCOPE_API_KEY");
      if (key == null || key.trim().isEmpty()) {
        throw new IllegalArgumentException("DASHSCOPE_API_KEY is required");
      }
      if (args.length < 1 || args.length > 2) {
        throw new IllegalArgumentException("usage: AsrWebsocketRecognize <input.wav> [output.txt]");
      }
      Path output = Paths.get(args.length == 2 ? args[1] : "asr-websocket.txt");
      AudioCommon.requireNewOutput(output);
      AudioCommon.PcmAudio audio = AudioCommon.readWav(Paths.get(args[0]), 16000);
      if (audio.pcm.length == 0) throw new IllegalArgumentException("empty input");
      try (DashScopeClient client = DashScopeClient.builder().apiKey(key).build();
          RecognitionSession session =
              client
                  .audio()
                  .asr()
                  .createSession(
                      AsrSessionParams.builder()
                          .model(MODEL)
                          .format("pcm")
                          .sampleRate(audio.sampleRate)
                          .build())) {
        try {
          session.start();
        } finally {
          requestId = session.getRequestId();
          taskId = session.getTaskId();
        }
        long start = System.nanoTime();
        int index = 0;
        for (byte[] frame :
            AudioPacer.pcmChunks(audio.pcm, AudioPacer.bytesPer100ms(audio.sampleRate))) {
          AudioPacer.pace(start, index++);
          session.sendAudioFrame(frame);
        }
        session.stop();
        StringBuilder text = new StringBuilder();
        for (AsrResult result : session.results()) {
          AsrResult.Sentence sentence = result.getSentence();
          if (sentence != null
              && Boolean.TRUE.equals(sentence.getSentenceEnd())
              && sentence.getText() != null
              && !sentence.getText().trim().isEmpty()) {
            if (text.length() > 0) text.append('\n');
            text.append(sentence.getText());
          }
        }
        LastResponse terminal = session.getLastResponse();
        requestId = session.getRequestId();
        if (terminal == null
            || !"task-finished".equals(terminal.getEvent())
            || text.length() == 0) {
          throw new IllegalStateException("recognition did not complete with final text");
        }
        AudioCommon.writeText(output, text.toString());
        AudioCommon.writeStats(output, MODEL, requestId, taskId, session.getUsage());
      }
    } catch (Exception error) {
      AudioCommon.logError(error, "ExampleFailed", null, requestId, taskId);
      System.exit(1);
    }
  }
}
