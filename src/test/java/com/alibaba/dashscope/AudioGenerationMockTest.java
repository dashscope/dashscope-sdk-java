// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.errors.BadRequestException;
import com.alibaba.dashscope.types.audio.AudioGenerateParams;
import com.alibaba.dashscope.types.audio.AudioGenerationResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

/** MockWebServer contract for {@code audio().generation()} (tts-next, plain JSON POST). */
@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class AudioGenerationMockTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  private static final String RESULT_JSON =
      "{\"output\":{\"finish_reason\":\"stop\",\"audio\":{\"data\":\"\","
          + "\"url\":\"https://audio.example/gen.wav\",\"id\":\"aud-1\","
          + "\"expires_at\":1760000000,\"duration\":3.5}},"
          + "\"usage\":{\"duration\":4},\"request_id\":\"rg1\"}";

  private MockWebServer server;
  private DashScopeClient client;

  @BeforeEach
  void setUp() throws IOException {
    server = new MockWebServer();
    server.start();
    client =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .build();
  }

  @AfterEach
  void tearDown() throws IOException {
    client.close();
    server.shutdown();
  }

  private static JsonNode bodyOf(RecordedRequest request) throws IOException {
    return MAPPER.readTree(request.getBody().readUtf8());
  }

  private static MockResponse okJson(String json) {
    return new MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody(json);
  }

  private static AudioGenerateParams.Builder base() {
    return AudioGenerateParams.builder()
        .model("qwen-audio-3.1-tts-next")
        .textPrompt("用 @voice1 的声音说：你好，世界");
  }

  @Test
  void generateWritesFullInputContract() throws Exception {
    server.enqueue(okJson(RESULT_JSON));
    AudioGenerationResult result =
        client
            .audio()
            .generation()
            .generate(
                base()
                    .references(
                        Arrays.asList(
                            AudioGenerateParams.Reference.ofUrl("https://a/ref1.wav"),
                            AudioGenerateParams.Reference.ofData("data:audio/wav;base64,AAAA")))
                    .format("mp3")
                    .sampleRate(24000)
                    .channels(1)
                    .volume(80)
                    .enableCbr(true)
                    .bitRate(128)
                    .quality(5)
                    .rate(1.2)
                    .seed(42)
                    .enableAigcTag(true)
                    .build());

    assertEquals("stop", result.getFinishReason());
    assertEquals("https://audio.example/gen.wav", result.getAudio().getUrl());
    assertEquals("", result.getAudio().getData());
    assertEquals("aud-1", result.getAudio().getId());
    assertEquals(Long.valueOf(1760000000L), result.getAudio().getExpiresAt());
    assertEquals(Double.valueOf(3.5), result.getAudio().getDuration());
    assertEquals(Integer.valueOf(4), result.getUsage().getDuration());
    assertEquals("rg1", result.getRequestId());

    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/services/audio/tts/SpeechSynthesizer", request.getPath());
    assertEquals("POST", request.getMethod());
    JsonNode body = bodyOf(request);
    assertEquals("qwen-audio-3.1-tts-next", body.get("model").asText());
    JsonNode input = body.get("input");
    assertEquals("用 @voice1 的声音说：你好，世界", input.get("text_prompt").asText());
    assertFalse(input.has("text"));
    assertFalse(input.has("voice"));
    JsonNode references = input.get("references");
    assertEquals("https://a/ref1.wav", references.get(0).get("audio_url").asText());
    assertFalse(references.get(0).has("audio_data"));
    assertEquals("data:audio/wav;base64,AAAA", references.get(1).get("audio_data").asText());
    assertFalse(references.get(1).has("audio_url"));
    assertEquals("mp3", input.get("format").asText());
    assertEquals(24000, input.get("sample_rate").asInt());
    assertEquals(1, input.get("channels").asInt());
    assertEquals(80, input.get("volume").asInt());
    assertTrue(input.get("enable_cbr").asBoolean());
    assertEquals(128, input.get("bit_rate").asInt());
    assertEquals(5, input.get("quality").asInt());
    assertEquals(1.2, input.get("rate").asDouble());
    assertEquals(42, input.get("seed").asInt());
    assertTrue(input.get("enable_aigc_tag").asBoolean());
    // Plain JSON exchange: exactly one request, no SSE follow-ups.
    assertEquals(1, server.getRequestCount());
  }

  @Test
  void minimalRequestOmitsUnsetFields() throws Exception {
    server.enqueue(okJson(RESULT_JSON));
    client.audio().generation().generate(base().build());
    JsonNode input = bodyOf(server.takeRequest(5, TimeUnit.SECONDS)).get("input");
    assertEquals(1, input.size());
    assertEquals("用 @voice1 的声音说：你好，世界", input.get("text_prompt").asText());
  }

  @Test
  void extraInputNamedFieldsWin() throws Exception {
    server.enqueue(okJson(RESULT_JSON));
    Map<String, Object> extra = new HashMap<>();
    extra.put("text_prompt", "hijack");
    extra.put("channels", 1);
    extra.put("future_knob", "x");
    client.audio().generation().generate(base().channels(2).extraInput(extra).build());
    JsonNode input = bodyOf(server.takeRequest(5, TimeUnit.SECONDS)).get("input");
    assertEquals("用 @voice1 的声音说：你好，世界", input.get("text_prompt").asText());
    assertEquals(2, input.get("channels").asInt());
    assertEquals("x", input.get("future_knob").asText());
  }

  @Test
  void errorEnvelopeRaisesAndLaxReturns() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(400)
            .setHeader("Content-Type", "application/json")
            .setBody(
                "{\"code\":\"CLIENT_ERROR\",\"message\":\"voice is not supported\","
                    + "\"request_id\":\"rg-err\"}"));
    assertThrows(
        BadRequestException.class, () -> client.audio().generation().generate(base().build()));
    try (DashScopeClient lax =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .raiseOnError(false)
            .build()) {
      server.enqueue(
          okJson(
              "{\"code\":\"CLIENT_ERROR\",\"message\":\"voice is not supported\","
                  + "\"request_id\":\"rg-err\"}"));
      AudioGenerationResult result = lax.audio().generation().generate(base().build());
      assertTrue(result.isError());
      assertEquals("CLIENT_ERROR", result.getCode());
      assertNull(result.getAudio());
    }
  }

  @Test
  void asyncGenerateCompletes() throws Exception {
    try (DashScopeAsyncClient async =
        DashScopeAsyncClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .build()) {
      server.enqueue(okJson(RESULT_JSON));
      AudioGenerationResult result =
          async.audio().generation().generate(base().build()).get(10, TimeUnit.SECONDS);
      assertEquals("https://audio.example/gen.wav", result.getAudio().getUrl());
      RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
      assertEquals("/services/audio/tts/SpeechSynthesizer", request.getPath());
      assertEquals(
          "用 @voice1 的声音说：你好，世界", bodyOf(request).get("input").get("text_prompt").asText());
      assertEquals(1, server.getRequestCount());
    }
  }
}
