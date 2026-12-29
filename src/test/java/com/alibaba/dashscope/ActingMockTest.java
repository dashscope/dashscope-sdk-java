// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.errors.ApiStatusException;
import com.alibaba.dashscope.resources.happyoyster.ActingService;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.happyoyster.ActingWorldCreateParams;
import com.alibaba.dashscope.types.happyoyster.EnterTravelResult;
import com.alibaba.dashscope.types.happyoyster.ImageRef;
import com.alibaba.dashscope.types.happyoyster.InstructParams;
import com.alibaba.dashscope.types.happyoyster.RewindParams;
import com.alibaba.dashscope.types.happyoyster.UpdateScriptParams;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class ActingMockTest {
  private static final String PREFIX = "/api/v2/apps/happyoyster-1.0-acting/openapi/v1";

  private MockWebServer server;
  private DashScopeClient client;
  private DashScopeAsyncClient asyncClient;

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
    asyncClient =
        DashScopeAsyncClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .build();
  }

  @AfterEach
  void tearDown() throws IOException {
    client.close();
    asyncClient.close();
    server.shutdown();
  }

  private void ok(String dataJson) {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setHeader("x-request-id", "rid-act")
            .setBody("{\"code\":0,\"message\":null,\"data\":" + dataJson + "}"));
  }

  private static ActingWorldCreateParams.Builder createParams() {
    return ActingWorldCreateParams.builder()
        .prompt("a swordsman on a rooftop")
        .firstFrameImage(ImageRef.builder().url("https://example.com/f.png").build());
  }

  @Test
  void createDefaultBody() throws Exception {
    ok("{\"encryptedWorldId\":\"enc_1\",\"status\":\"generating\",\"firstFrame\":null}");
    client.happyoyster().acting().createWorld(createParams().build());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("POST", request.getMethod());
    assertEquals(PREFIX + "/worlds", request.getPath());
    JsonNode body = JsonSupport.readTree(request.getBody().readUtf8());
    assertEquals("a swordsman on a rooftop", body.get("prompt").asText());
    assertEquals("https://example.com/f.png", body.get("firstFrameImage").get("url").asText());
    // server defaults: resolution 480p, aspectRatio 9:16, async true — SDK omits unset optionals
    assertFalse(body.has("resolution"));
    assertFalse(body.has("aspectRatio"));
    assertFalse(body.has("async"));
    assertFalse(body.has("creationModel"));
    assertFalse(body.has("uploadMode"));
    assertFalse(body.has("refWorldId"));
  }

  @Test
  void createExplicitOptions() throws Exception {
    ok("{\"encryptedWorldId\":\"enc_2\",\"status\":\"generating\",\"firstFrame\":null}");
    client
        .happyoyster()
        .acting()
        .createWorld(
            createParams()
                .resolution("720p")
                .aspectRatio("16:9")
                .async(false)
                .refWorldId("enc_0")
                .creationModel("simple")
                .uploadMode("first_frame")
                .build());
    JsonNode body =
        JsonSupport.readTree(server.takeRequest(5, TimeUnit.SECONDS).getBody().readUtf8());
    assertEquals("720p", body.get("resolution").asText());
    assertEquals("16:9", body.get("aspectRatio").asText());
    assertEquals(false, body.get("async").asBoolean());
    assertEquals("enc_0", body.get("refWorldId").asText());
    assertEquals("simple", body.get("creationModel").asText());
    assertEquals("first_frame", body.get("uploadMode").asText());
  }

  @Test
  void createValidationRejectsBeforeIo() {
    ok("{\"encryptedWorldId\":\"enc_x\",\"status\":\"generating\",\"firstFrame\":null}");
    assertThrows(
        IllegalArgumentException.class, () -> client.happyoyster().acting().createWorld(null));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            client
                .happyoyster()
                .acting()
                .createWorld(
                    ActingWorldCreateParams.builder()
                        .firstFrameImage(
                            ImageRef.builder().url("https://example.com/f.png").build())
                        .build()));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            client
                .happyoyster()
                .acting()
                .createWorld(ActingWorldCreateParams.builder().prompt("p").build()));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            client
                .happyoyster()
                .acting()
                .createWorld(
                    ActingWorldCreateParams.builder()
                        .prompt("p")
                        .firstFrameImage(
                            ImageRef.builder()
                                .url("https://example.com/f.png")
                                .base64("AAAA")
                                .build())
                        .build()));
    // Acting surface must not expose Directing-only controls (spec §3/§6).
    assertThrows(
        NoSuchMethodException.class,
        () -> ActingService.class.getMethod("rewindTravel", RewindParams.class));
    assertThrows(
        NoSuchMethodException.class,
        () -> ActingService.class.getMethod("updateScript", UpdateScriptParams.class));
    assertEquals(0, server.getRequestCount());
  }

  @Test
  void pauseTravel() throws Exception {
    ok("{\"encryptedTravelId\":\"trvl_1\",\"status\":\"paused\"}");
    assertEquals("paused", client.happyoyster().acting().pauseTravel("trvl_1").getStatus());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("POST", request.getMethod());
    assertEquals(PREFIX + "/travels/pause", request.getPath());
    assertEquals(
        "trvl_1",
        JsonSupport.readTree(request.getBody().readUtf8()).get("encryptedTravelId").asText());
  }

  @Test
  void resumeTravel() throws Exception {
    ok("{\"encryptedTravelId\":\"trvl_1\",\"status\":\"running\"}");
    assertEquals("running", client.happyoyster().acting().resumeTravel("trvl_1").getStatus());
    assertEquals(PREFIX + "/travels/resume", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void sendInstruct() throws Exception {
    ok("{\"encryptedTravelId\":\"trvl_1\",\"content\":\"draw the sword\",\"accepted\":true}");
    com.alibaba.dashscope.types.happyoyster.InstructResult result =
        client
            .happyoyster()
            .acting()
            .sendInstruct(
                InstructParams.builder()
                    .encryptedTravelId("trvl_1")
                    .content("draw the sword")
                    .clientRequestId("req-9")
                    .build());
    assertTrue(result.getAccepted());
    assertEquals("draw the sword", result.getContent());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals(PREFIX + "/travels/instruct", request.getPath());
    JsonNode body = JsonSupport.readTree(request.getBody().readUtf8());
    assertEquals("draw the sword", body.get("content").asText());
    assertEquals("req-9", body.get("clientRequestId").asText());
    assertFalse(body.has("userAgent"));
  }

  @Test
  void enterTravelOmitsMaxExperienceTime() throws Exception {
    ok(
        "{\"encryptedTravelId\":\"trvl_1\",\"encryptedWorldId\":\"enc_1\",\"mode\":3,"
            + "\"creationModel\":\"simple\",\"playUrl\":null,"
            + "\"firstFrame\":\"https://example.com/f.png\",\"rtcConfig\":null,"
            + "\"version\":\"actingV2\",\"aspectRatio\":\"9:16\","
            + "\"noStreamAutoEndTimeoutSec\":30,\"maxExperienceTimeSec\":null}");
    EnterTravelResult result = client.happyoyster().acting().enterTravel("tk_1");
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals(PREFIX + "/travels/enter-travel", request.getPath());
    JsonNode body = JsonSupport.readTree(request.getBody().readUtf8());
    assertEquals("tk_1", body.get("ticket").asText());
    assertFalse(body.has("maxExperienceTimeSec")); // Acting forbids the field (ledger ruling)
    assertEquals("actingV2", result.getVersion());
    assertEquals("9:16", result.getAspectRatio());
    assertEquals(3, result.getMode().intValue());
    assertNull(result.getMaxExperienceTimeSec());
    assertNull(result.getRtcConfig());
  }

  @Test
  void asyncTwinsAndErrorViaFuture() throws Exception {
    ok("{\"encryptedWorldId\":\"enc_a\",\"status\":\"generating\",\"firstFrame\":null}");
    assertEquals(
        "enc_a",
        asyncClient
            .happyoyster()
            .acting()
            .createWorld(createParams().build())
            .get(5, TimeUnit.SECONDS)
            .getEncryptedWorldId());
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setBody(
                "{\"code\":400000,\"message\":\"Invalid request parameters.\",\"data\":null}"));
    ExecutionException e =
        assertThrows(
            ExecutionException.class,
            () ->
                asyncClient
                    .happyoyster()
                    .acting()
                    .createWorld(createParams().build())
                    .get(5, TimeUnit.SECONDS));
    assertTrue(e.getCause() instanceof ApiStatusException);
    assertEquals("400000", ((ApiStatusException) e.getCause()).getCode());
  }
}
