// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.audio;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.errors.DashScopeException;
import com.alibaba.dashscope.resources.audio.RecognitionListener;
import com.alibaba.dashscope.resources.audio.RecognitionSession;
import com.alibaba.dashscope.types.audio.AsrResult;
import com.alibaba.dashscope.types.audio.AsrSessionParams;
import java.io.ByteArrayOutputStream;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import javax.sound.sampled.TargetDataLine;

/** Microphone ASR: {@code [--seconds 5] [--output mic.txt] [--recording take.wav]}. */
public final class AsrMicrophoneRecognize {
  private static final String MODEL = "qwen-audio-3.1-asr-flash-streaming";

  public static void main(String[] args) {
    String requestId = null;
    String taskId = null;
    TargetDataLine line = null;
    try {
      String key = System.getenv("DASHSCOPE_API_KEY");
      if (key == null || key.trim().isEmpty()) {
        throw new IllegalArgumentException("DASHSCOPE_API_KEY is required");
      }
      double seconds = 5;
      Path output = Paths.get("mic.txt");
      Path recording = null;
      for (int i = 0; i < args.length; i++) {
        if (i + 1 >= args.length) throw new IllegalArgumentException("missing argument value");
        switch (args[i]) {
          case "--seconds":
            seconds = Double.parseDouble(args[++i]);
            break;
          case "--output":
            output = Paths.get(args[++i]);
            break;
          case "--recording":
            recording = Paths.get(args[++i]);
            break;
          default:
            throw new IllegalArgumentException("unknown argument");
        }
      }
      if (!Double.isFinite(seconds) || seconds <= 0 || seconds > 300) {
        throw new IllegalArgumentException("seconds must be finite and in (0, 300]");
      }
      AudioCommon.requireNewOutput(output);
      if (recording != null) {
        AudioCommon.requireNewOutput(recording);
        if (!recording.toString().toLowerCase(java.util.Locale.ROOT).endsWith(".wav")
            || recording.toAbsolutePath().normalize().equals(output.toAbsolutePath().normalize())) {
          throw new IllegalArgumentException("recording must be a distinct WAV output");
        }
      }
      int sampleRate = 16000;
      long remaining = Math.round(seconds * sampleRate);
      if (remaining == 0) throw new IllegalArgumentException("capture must include a PCM sample");
      ByteArrayOutputStream captured = new ByteArrayOutputStream();
      try (DashScopeClient client = DashScopeClient.builder().apiKey(key).build();
          RecognitionSession session =
              client
                  .audio()
                  .asr()
                  .createSession(
                      AsrSessionParams.builder()
                          .model(MODEL)
                          .format("pcm")
                          .sampleRate(sampleRate)
                          .build(),
                      RequestOptions.builder().timeout(Duration.ofSeconds(30)).build())) {
        StringBuilder transcript = new StringBuilder();
        AtomicReference<Throwable> listenerFailure = new AtomicReference<>();
        session.setListener(
            new RecognitionListener() {
              @Override
              public void onResult(AsrResult result) {
                AsrResult.Sentence sentence = result.getSentence();
                if (sentence != null
                    && Boolean.TRUE.equals(sentence.getSentenceEnd())
                    && sentence.getText() != null
                    && !sentence.getText().trim().isEmpty()) {
                  if (transcript.length() > 0) transcript.append('\n');
                  transcript.append(sentence.getText());
                }
              }

              @Override
              public void onError(Throwable error) {
                listenerFailure.set(error);
              }
            });
        line = AudioCommon.microphone(sampleRate);
        try {
          session.start();
        } finally {
          requestId = session.getRequestId();
          taskId = session.getTaskId();
        }
        while (remaining > 0) {
          int samples = (int) Math.min(sampleRate / 10, remaining);
          byte[] frame = new byte[samples * 2];
          int offset = 0;
          while (offset < frame.length) {
            int read = line.read(frame, offset, frame.length - offset);
            if (read <= 0 || read % 2 != 0) throw new IllegalStateException("incomplete PCM frame");
            offset += read;
          }
          session.sendAudioFrame(frame);
          if (recording != null) captured.write(frame, 0, frame.length);
          remaining -= samples;
        }
        line.stop();
        line.close();
        line = null;
        session.stop();
        if (!session.awaitCompletion(Duration.ofSeconds(30))) {
          throw new IllegalStateException("timed out waiting for the recognition listener");
        }
        requestId = session.getRequestId();
        Throwable failure = listenerFailure.get();
        if (failure != null) throw new IllegalStateException("recognition listener failed", failure);
        String text = transcript.toString();
        if (text.trim().isEmpty()) throw new IllegalStateException("no final transcript");
        AudioCommon.writeText(output, text);
        AudioCommon.writeStats(output, MODEL, requestId, taskId, session.getUsage());
        if (recording != null) AudioCommon.writeWav(recording, captured.toByteArray(), sampleRate);
        System.out.println(
            "code=Succeeded requestId="
                + AudioCommon.safeDiagnostic(requestId, "null")
                + " taskId="
                + AudioCommon.safeDiagnostic(taskId, "null"));
      }
    } catch (Exception error) {
      Throwable cause = error;
      while (!(cause instanceof DashScopeException) && cause.getCause() != null)
        cause = cause.getCause();
      AudioCommon.logError(
          cause instanceof DashScopeException ? (DashScopeException) cause : error,
          "ExampleFailed",
          null,
          requestId,
          taskId);
      if (line != null) {
        line.stop();
        line.close();
      }
      System.exit(1);
    } finally {
      if (line != null) {
        line.stop();
        line.close();
      }
    }
  }
}
