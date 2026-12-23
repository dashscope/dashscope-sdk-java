// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.audio;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.types.audio.Voice;
import com.alibaba.dashscope.types.audio.VoiceCreateParams;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Path;
import java.nio.file.Paths;
import okhttp3.HttpUrl;

/** Voice cloning: {@code <https-reference-audio-url> [voice.json]}. */
public final class VoiceCloneManage {
  private static final String MODEL = "qwen-audio-3.0-tts-flash";

  public static void main(String[] args) {
    String code = "ExampleFailed";
    Integer statusCode = null;
    String requestId = null;
    try {
      String key = System.getenv("DASHSCOPE_API_KEY");
      if (key == null || key.trim().isEmpty()) {
        throw new IllegalArgumentException("DASHSCOPE_API_KEY is required");
      }
      if (args.length < 1 || args.length > 2) {
        throw new IllegalArgumentException(
            "usage: VoiceCloneManage <https-reference-audio-url> [voice.json]");
      }
      HttpUrl url = HttpUrl.parse(args[0]);
      if (url == null
          || !url.isHttps()
          || !url.username().isEmpty()
          || !url.password().isEmpty()
          || url.fragment() != null) {
        throw new IllegalArgumentException("need HTTPS URL without userinfo or fragment");
      }
      Path output = Paths.get(args.length == 2 ? args[1] : "voice.json");
      AudioCommon.requireNewOutput(output);
      try (DashScopeClient client = DashScopeClient.builder().apiKey(key).build()) {
        Voice voice =
            client
                .audio()
                .voices()
                .create(
                    VoiceCreateParams.builder()
                        .targetModel(MODEL)
                        .prefix("demo")
                        .url(url.toString())
                        .build());
        requestId = voice.getRequestId();
        statusCode = voice.getStatusCode();
        if (voice.isError() || voice.getVoiceId() == null) {
          code = voice.getCode() == null ? "CreateFailed" : voice.getCode();
          throw new IllegalStateException("voice creation failed");
        }
        String voiceId = voice.getVoiceId();
        try {
          for (int attempt = 0; attempt < 150; attempt++) {
            Voice queried = client.audio().voices().get(voiceId);
            requestId = queried.getRequestId();
            statusCode = queried.getStatusCode();
            if (queried.isError()) {
              code = queried.getCode();
              throw new IllegalStateException("voice query failed");
            }
            voice = queried;
            if ("OK".equals(voice.getStatus())) break;
            code = "VoiceNotReady";
            if (!"DEPLOYING".equals(voice.getStatus())) {
              throw new IllegalStateException("voice is unavailable");
            }
            if (attempt < 149) Thread.sleep(2000);
          }
          if (!"OK".equals(voice.getStatus()))
            throw new IllegalStateException("voice is not ready");
        } finally {
          // Keep the identifier and actual last known readiness even after failure/interruption.
          ObjectMapper mapper = new ObjectMapper();
          ObjectNode saved = mapper.createObjectNode();
          saved.put("voice_id", voiceId);
          saved.put("target_model", MODEL);
          saved.put("status", voice.getStatus());
          saved.put("ready", "OK".equals(voice.getStatus()));
          AudioCommon.writeText(
              output, mapper.writerWithDefaultPrettyPrinter().writeValueAsString(saved));
          AudioCommon.writeStats(output, MODEL, requestId, null, null);
        }
        System.out.println(
            "code=VoiceReady statusCode="
                + statusCode
                + " requestId="
                + AudioCommon.safeDiagnostic(requestId, "null"));
      }
    } catch (Exception error) {
      AudioCommon.logError(error, code, statusCode, requestId, null);
      System.exit(1);
    }
  }
}
