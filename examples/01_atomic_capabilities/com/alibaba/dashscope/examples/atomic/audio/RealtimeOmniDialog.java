// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.audio;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.examples.atomic.audio.AudioCommon.ExampleFailure;
import com.alibaba.dashscope.resources.audio.AudioPacer;
import com.alibaba.dashscope.resources.audio.RealtimeSession;
import com.alibaba.dashscope.types.audio.RealtimeEvent;
import com.alibaba.dashscope.types.audio.RealtimeParams;
import com.alibaba.dashscope.types.audio.UpdateSessionParams;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.ByteArrayOutputStream;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;

/** One file turn: input.wav output.wav [--no-play]. No server VAD. */
public final class RealtimeOmniDialog {
  private static final String MODEL = "qwen3.8-omni-flash-realtime";

  public static void main(String[] args) {
    String requestId = null;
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
      try (DashScopeClient client =
              DashScopeClient.builder().apiKey(key).timeout(Duration.ofSeconds(30)).build();
          RealtimeSession session =
              client.audio().realtime().connect(RealtimeParams.builder().model(MODEL).build())) {
        session.updateSession(
            UpdateSessionParams.builder()
                .modalities(Arrays.asList("text", "audio"))
                .voice("longanlingxin")
                .inputAudio(UpdateSessionParams.AudioFormat.of("pcm", 16000))
                .outputAudio(UpdateSessionParams.AudioFormat.of("pcm", 24000))
                .enableInputAudioTranscription(false)
                .enableTurnDetection(false)
                .parameters(Collections.singletonMap("instructions", "请用简洁自然的中文回答。"))
                .build());
        // Keep this single-use iterator: the SDK reader queues events even during upload.
        Iterator<RealtimeEvent> events = session.typedEvents().iterator();
        boolean updated = false;
        while (events.hasNext()) {
          RealtimeEvent event = events.next();
          String id = event.getRaw().path("request_id").asText(null);
          if (id != null) requestId = id;
          if (event.getType() == RealtimeEvent.Type.ERROR)
            throw new ExampleFailure(
                AudioCommon.safeDiagnostic(event.getErrorCode(), "ServerError"));
          if (event.getType() == RealtimeEvent.Type.SESSION_UPDATED) {
            updated = true;
            break;
          }
        }
        if (!updated) throw new ExampleFailure("MissingSessionUpdated");
        long start = System.nanoTime();
        int index = 0;
        for (byte[] frame : AudioPacer.pcmChunks(audio.pcm, AudioPacer.bytesPer100ms(16000))) {
          AudioPacer.pace(start, index++);
          session.appendAudio(frame);
        }
        session.commit();
        session.createResponse();

        ByteArrayOutputStream pcm = new ByteArrayOutputStream();
        StringBuilder spoken = new StringBuilder();
        StringBuilder text = new StringBuilder();
        JsonNode usage = null;
        String responseId = null;
        boolean completed = false;
        while (!completed && events.hasNext()) {
          RealtimeEvent event = events.next();
          String id = event.getRaw().path("request_id").asText(null);
          if (id != null) requestId = id;
          String type = event.getWireType();
          if ((type.startsWith("response.audio.")
                  || type.startsWith("response.audio_transcript.")
                  || type.startsWith("response.text."))
              && (responseId == null
                  || !responseId.equals(event.getRaw().path("response_id").asText(null))))
            throw new ExampleFailure("UnexpectedResponse");
          switch (event.getType()) {
            case ERROR:
              throw new ExampleFailure(
                  AudioCommon.safeDiagnostic(event.getErrorCode(), "ServerError"));
            case RESPONSE_CREATED:
              if (responseId != null || event.getResponseId() == null)
                throw new ExampleFailure("UnexpectedResponse");
              responseId = event.getResponseId();
              break;
            case AUDIO_DELTA:
              byte[] delta = event.getAudio();
              if (delta == null) throw new ExampleFailure("InvalidReplyAudio");
              pcm.write(delta, 0, delta.length);
              break;
            case TRANSCRIPT_DELTA:
              append(spoken, event.getTranscript());
              break;
            case TRANSCRIPT_DONE:
              replace(spoken, event.getTranscript());
              break;
            case TEXT_DELTA:
              append(text, event.getText());
              break;
            case TEXT_DONE:
              replace(text, event.getText());
              break;
            case RESPONSE_DONE:
              if (responseId == null || !responseId.equals(event.getResponseId()))
                throw new ExampleFailure("UnexpectedResponse");
              if (!"completed".equals(event.getResponseStatus()))
                throw new ExampleFailure("ResponseNotCompleted");
              JsonNode snapshot = event.getRaw().path("response").path("usage");
              if (snapshot.isObject() && snapshot.size() > 0) usage = snapshot;
              completed = true;
              break;
            default:
              break;
          }
        }
        if (!completed) throw new ExampleFailure("MissingResponseDone");
        if (pcm.size() == 0 || pcm.size() % 2 != 0) throw new ExampleFailure("InvalidReplyAudio");
        AudioCommon.writeWav(output, pcm.toByteArray(), 24000);
        AudioCommon.writeText(
            Paths.get(output + ".txt"), (spoken.length() > 0 ? spoken : text).toString());
        AudioCommon.writeRawStats(output, MODEL, requestId, null, usage);
      } // Close only after consuming the matching response.done; close preserves queued frames for draining.
      System.out.println("code=ArtifactsSaved");
      if (args.length == 2) AudioCommon.play(output);
    } catch (Exception error) {
      AudioCommon.logError(error, "ExampleFailure", null, requestId, null);
      System.exit(1);
    }
  }

  private static void append(StringBuilder target, String value) {
    if (value != null) target.append(value);
  }

  private static void replace(StringBuilder target, String value) {
    if (value != null && !value.isEmpty()) {
      target.setLength(0);
      target.append(value);
    }
  }
}
