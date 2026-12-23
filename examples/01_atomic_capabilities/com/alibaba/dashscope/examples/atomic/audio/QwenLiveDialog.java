// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.audio;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.examples.atomic.audio.AudioCommon.ExampleFailure;
import com.alibaba.dashscope.resources.audio.AudioPacer;
import com.alibaba.dashscope.resources.audio.QwenLiveSession;
import com.alibaba.dashscope.types.audio.QwenLiveDelegation;
import com.alibaba.dashscope.types.audio.QwenLiveDelegationType;
import com.alibaba.dashscope.types.audio.QwenLiveEvent;
import com.alibaba.dashscope.types.audio.QwenLiveParams;
import com.alibaba.dashscope.types.audio.QwenLiveResponsesConfig;
import com.alibaba.dashscope.types.audio.QwenLiveSessionConfig;
import com.alibaba.dashscope.types.audio.QwenLiveTurnDetection;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.ByteArrayOutputStream;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.Collections;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.concurrent.TimeUnit;

/**
 * VAD file demo: input.wav output.wav [--no-play]. Duplex streams audio continuously, so completion
 * is response.completed plus a grace window, or session.closed — never a quiet window.
 */
public final class QwenLiveDialog {
  private static final String MODEL = "qwen-audio-3.1-live";
  private static final long GRACE_NANOS = TimeUnit.SECONDS.toNanos(3);

  public static void main(String[] args) {
    Reply reply = new Reply();
    try {
      String key = System.getenv("DASHSCOPE_API_KEY");
      if (key == null || key.trim().isEmpty()) throw new ExampleFailure("MissingApiKey");
      if ((args.length != 2 && args.length != 3)
          || args[0].startsWith("--")
          || args[1].startsWith("--")
          || (args.length == 3 && !"--no-play".equals(args[2]))) {
        throw new ExampleFailure("InvalidArguments");
      }
      Path input = Paths.get(args[0]);
      Path output = Paths.get(args[1]);
      if (!output.toString().toLowerCase(java.util.Locale.ROOT).endsWith(".wav")) {
        throw new ExampleFailure("InvalidOutputFormat");
      }
      AudioCommon.requireNewOutput(output);
      if (java.nio.file.Files.exists(Paths.get(output + ".txt")))
        throw new ExampleFailure("OutputExists");
      AudioCommon.PcmAudio audio = AudioCommon.readWav(input, 16000);
      if (audio.pcm.length < 3200 || audio.pcm.length > 640000 || audio.pcm.length % 2 != 0) {
        throw new ExampleFailure("InvalidInputAudio");
      }
      boolean completedByGrace = false;
      try (DashScopeClient client =
              DashScopeClient.builder().apiKey(key).timeout(Duration.ofSeconds(30)).build();
          QwenLiveSession session =
              client.audio().live().connect(QwenLiveParams.builder().model(MODEL).build())) {
        session.updateSession(
            QwenLiveSessionConfig.builder()
                .model("qwen-audio-4.0-realtime-preview")
                .instructions("用简洁自然的中文回答。")
                .inputAudioFormat("pcm")
                .outputAudioFormat("pcm")
                .turnDetection(QwenLiveTurnDetection.builder().type("duplex").build())
                .delegation(
                    QwenLiveDelegation.builder()
                        .type(QwenLiveDelegationType.RESPONSES)
                        .responses(
                            QwenLiveResponsesConfig.builder()
                                .model("qwen4-max")
                                .instructions("直接回答用户问题，不使用外部工具")
                                .tools(Collections.emptyList())
                                .build())
                        .build())
                .build());
        Iterator<QwenLiveEvent> events = session.typedEvents().iterator();
        boolean updated = false;
        while (events.hasNext()) {
          QwenLiveEvent event = events.next();
          String id = event.getRaw().path("request_id").asText(null);
          if (id != null) reply.requestId = id;
          if (event.getType() == QwenLiveEvent.Type.ERROR)
            throw new ExampleFailure(
                AudioCommon.safeDiagnostic(event.getErrorCode(), "ServerError"));
          if (event.getType() == QwenLiveEvent.Type.SESSION_UPDATED) {
            updated = true;
            break;
          }
        }
        if (!updated) throw new ExampleFailure("MissingSessionUpdated");
        // A blocking iterator needs a receiver to bound the grace-window wait.
        Thread receiver =
            new Thread(
                () -> {
                  try {
                    while (events.hasNext()) {
                      QwenLiveEvent event = events.next();
                      synchronized (reply) {
                        String id = event.getRaw().path("request_id").asText(null);
                        if (id != null) reply.requestId = id;
                        switch (event.getType()) {
                          case ERROR:
                            throw new ExampleFailure(
                                AudioCommon.safeDiagnostic(event.getErrorCode(), "ServerError"));
                          case OUTPUT_AUDIO_DELTA:
                            byte[] delta = event.getAudio();
                            if (delta == null) throw new ExampleFailure("InvalidReplyAudio");
                            reply.pcm.write(delta, 0, delta.length);
                            break;
                          case INPUT_TRANSCRIPT_DELTA:
                            append(reply.source, event.getTranscript());
                            break;
                          case OUTPUT_TRANSCRIPT_DELTA:
                            append(reply.transcript, event.getTranscript());
                            break;
                          case RESPONSE_EVENT:
                            JsonNode inner = event.getEvent();
                            if (inner != null
                                && "response.completed".equals(inner.path("type").asText()))
                              reply.completedAtNanos = System.nanoTime();
                            break;
                          case USAGE_UPDATED:
                            JsonNode usage = event.getRaw().path("usage");
                            if (usage.isObject() && usage.size() > 0) reply.usage = usage;
                            break;
                          case SESSION_CLOSED:
                            JsonNode finalUsage = event.getRaw().path("usage");
                            if (finalUsage.isObject() && finalUsage.size() > 0)
                              reply.usage = finalUsage;
                            reply.serverClosed = true;
                            reply.notifyAll();
                            return;
                          default:
                            break; // Never log delegated response.event payloads.
                        }
                        reply.notifyAll();
                      }
                    }
                    synchronized (reply) {
                      if (!reply.localClosing && !reply.serverClosed)
                        throw new ExampleFailure("MissingSessionClosed");
                    }
                  } catch (RuntimeException failure) {
                    synchronized (reply) {
                      if (!reply.localClosing || !(failure instanceof NoSuchElementException)) {
                        reply.failure = failure;
                      }
                      reply.notifyAll();
                    }
                  }
                },
                "live-receiver");
        receiver.start();
        try {
          long start = System.nanoTime();
          int index = 0;
          for (byte[] frame : AudioPacer.pcmChunks(audio.pcm, AudioPacer.bytesPer100ms(16000))) {
            synchronized (reply) {
              if (reply.failure != null) throw reply.failure;
            }
            AudioPacer.pace(start, index++);
            session.appendAudio(frame);
          }
          // Five paced 100 ms silence frames let VAD settle; no commit/createResponse.
          byte[] silence = new byte[AudioPacer.bytesPer100ms(16000)];
          for (int i = 0; i < 5; i++) {
            synchronized (reply) {
              if (reply.failure != null) throw reply.failure;
            }
            AudioPacer.pace(start, index++);
            session.appendAudio(silence);
          }
          long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
          synchronized (reply) {
            while (!reply.serverClosed) {
              if (reply.failure != null) throw reply.failure;
              long now = System.nanoTime();
              if (reply.completedAtNanos > 0 && now - reply.completedAtNanos >= GRACE_NANOS) {
                completedByGrace = true;
                break; // Front-end audio may still be draining: grace window, not a hard ACK.
              }
              long wait = deadline - now;
              if (wait <= 0) throw new ExampleFailure("ReplyTimeout");
              if (reply.completedAtNanos > 0)
                wait = Math.min(wait, reply.completedAtNanos + GRACE_NANOS - now);
              TimeUnit.NANOSECONDS.timedWait(reply, Math.max(1, wait));
            }
            if (reply.failure != null) throw reply.failure;
          }
        } finally {
          synchronized (reply) {
            reply.localClosing = true;
          }
          session.close(); // Releases the blocked iterator; buffered frames stay readable until drained.
          receiver.join(5000);
          if (receiver.isAlive()) throw new ExampleFailure("ReceiverCleanupTimeout");
        }
        if (reply.failure != null) throw reply.failure;
        session.awaitClosed(
            Duration.ofSeconds(5)); // Best-effort close ACK only, not reply completion.
        if (reply.pcm.size() == 0 || reply.pcm.size() % 2 != 0)
          throw new ExampleFailure("InvalidReplyAudio");
        AudioCommon.writeWav(output, reply.pcm.toByteArray(), 24000);
        AudioCommon.writeText(
            Paths.get(output + ".txt"),
            "input:\n" + reply.source + "\noutput:\n" + reply.transcript);
        AudioCommon.writeRawStats(output, MODEL, reply.requestId, null, reply.usage);
      }
      System.out.println(completedByGrace ? "code=ResponseCompleted" : "code=SessionClosed");
      if (args.length == 2) AudioCommon.play(output);
    } catch (Exception error) {
      AudioCommon.logError(error, "ExampleFailure", null, reply.requestId, null);
      System.exit(1);
    }
  }

  /** Only state shared with the receiver; no SDK lifecycle is hidden here. */
  private static final class Reply {
    final ByteArrayOutputStream pcm = new ByteArrayOutputStream();
    final StringBuilder source = new StringBuilder();
    final StringBuilder transcript = new StringBuilder();
    long completedAtNanos;
    boolean serverClosed;
    boolean localClosing;
    RuntimeException failure;
    String requestId;
    JsonNode usage;
  }

  private static void append(StringBuilder target, String value) {
    if (value != null) target.append(value);
  }
}
