// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.errors.ApiConnectionException;
import com.alibaba.dashscope.errors.ApiStatusException;
import com.alibaba.dashscope.errors.ServiceUnavailableException;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.happyoyster.AdventureWorldCreateParams;
import com.alibaba.dashscope.types.happyoyster.EndTravelParams;
import com.alibaba.dashscope.types.happyoyster.EnterTravelParams;
import com.alibaba.dashscope.types.happyoyster.EnterTravelResult;
import com.alibaba.dashscope.types.happyoyster.ImageRef;
import com.alibaba.dashscope.types.happyoyster.TravelListParams;
import com.alibaba.dashscope.types.happyoyster.TravelPage;
import com.alibaba.dashscope.types.happyoyster.WorldListParams;
import com.alibaba.dashscope.types.happyoyster.WorldPage;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okhttp3.mockwebserver.SocketPolicy;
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
class AdventureMockTest {
  private static final String PREFIX = "/api/v2/apps/happyoyster-1.0-adventure/openapi/v1";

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
            .setHeader("x-request-id", "rid-adv")
            .setBody("{\"code\":0,\"message\":null,\"data\":" + dataJson + "}"));
  }

  private static AdventureWorldCreateParams.Builder createParams() {
    return AdventureWorldCreateParams.builder()
        .perspective("first_person")
        .prompt("a quiet valley at dawn")
        .firstFrameImage(
            ImageRef.builder().url("https://example.com/f.png").referenceType("default").build());
  }

  private void useDefaultRetryClients() {
    client.close();
    asyncClient.close();
    client =
        DashScopeClient.builder().apiKey("test-key").baseUrl(server.url("/").toString()).build();
    asyncClient =
        DashScopeAsyncClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .build();
  }

  private static MockResponse unavailable() {
    return new MockResponse().setResponseCode(503).setHeader("Retry-After-ms", "0").setBody("{}");
  }

  private void assertDefaultsToZeroRetries(Runnable action) {
    useDefaultRetryClients();
    server.enqueue(unavailable());
    server.enqueue(unavailable());
    server.enqueue(unavailable());

    assertThrows(ServiceUnavailableException.class, action::run);

    assertEquals(1, server.getRequestCount());
  }

  @Test
  void createWorldSendsExactBody() throws Exception {
    ok("{\"encryptedWorldId\":\"enc_1\",\"status\":\"generating\",\"firstFrame\":null}");
    client
        .happyoyster()
        .adventure()
        .createWorld(
            createParams().async(false).refWorldId("enc_0").creationModel("simple").build());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("POST", request.getMethod());
    assertEquals(PREFIX + "/worlds", request.getPath());
    JsonNode body = JsonSupport.readTree(request.getBody().readUtf8());
    assertEquals(false, body.get("async").asBoolean());
    assertEquals("first_person", body.get("perspective").asText());
    assertEquals("a quiet valley at dawn", body.get("prompt").asText());
    assertEquals("simple", body.get("creationModel").asText());
    assertEquals("enc_0", body.get("refWorldId").asText());
    assertEquals("https://example.com/f.png", body.get("firstFrameImage").get("url").asText());
    assertEquals("default", body.get("firstFrameImage").get("referenceType").asText());
    assertFalse(body.get("firstFrameImage").has("base64"));
    assertFalse(body.has("uploadMode"));
  }

  @Test
  void createWorldBase64AndAsyncDefaultOmitted() throws Exception {
    ok("{\"encryptedWorldId\":\"enc_2\",\"status\":\"generating\",\"firstFrame\":null}");
    client
        .happyoyster()
        .adventure()
        .createWorld(
            AdventureWorldCreateParams.builder()
                .perspective("third_person")
                .prompt("p")
                .firstFrameImage(ImageRef.builder().base64("data:image/png;base64,AAAA").build())
                .build());
    JsonNode body = JsonSupport.readTree(server.takeRequest().getBody().readUtf8());
    assertFalse(body.has("async")); // server default true; SDK omits unset optional
    assertEquals("data:image/png;base64,AAAA", body.get("firstFrameImage").get("base64").asText());
    assertFalse(body.get("firstFrameImage").has("url"));
  }

  @Test
  void createWorldValidationRejectsBeforeIo() {
    ok("{\"encryptedWorldId\":\"enc_x\",\"status\":\"generating\",\"firstFrame\":null}");
    assertThrows(
        IllegalArgumentException.class, () -> client.happyoyster().adventure().createWorld(null));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            client.happyoyster().adventure().createWorld(createParams().perspective(" ").build()));
    assertThrows(
        IllegalArgumentException.class,
        () -> client.happyoyster().adventure().createWorld(createParams().prompt(null).build()));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            client
                .happyoyster()
                .adventure()
                .createWorld(createParams().firstFrameImage(null).build()));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            client
                .happyoyster()
                .adventure()
                .createWorld(
                    createParams()
                        .firstFrameImage(
                            ImageRef.builder().url("https://x/f.png").base64("AAAA").build())
                        .build()));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            client
                .happyoyster()
                .adventure()
                .createWorld(createParams().firstFrameImage(ImageRef.builder().build()).build()));
    assertEquals(0, server.getRequestCount());
  }

  @Test
  void getWorldBuildStatusPathAndQuery() throws Exception {
    ok(
        "{\"encryptedWorldId\":\"enc_1\",\"status\":\"ready\","
            + "\"firstFrame\":\"https://cdn/f.jpg\",\"name\":\"Valley\",\"mode\":1}");
    assertEquals(
        "ready", client.happyoyster().adventure().getWorldBuildStatus("enc_1").getStatus());
    RecordedRequest request = server.takeRequest();
    assertEquals("GET", request.getMethod());
    assertEquals(PREFIX + "/worlds/build-status?encryptedWorldId=enc_1", request.getPath());
  }

  @Test
  void getTicketSendsWorldId() throws Exception {
    ok("{\"ticket\":\"tk_1\",\"expiresIn\":1800,\"encryptedWorldId\":\"enc_1\"}");
    assertEquals("tk_1", client.happyoyster().adventure().getTicket("enc_1").getTicket());
    RecordedRequest request = server.takeRequest();
    assertEquals("POST", request.getMethod());
    assertEquals(PREFIX + "/worlds/get-travel-credential", request.getPath());
    assertEquals(
        "enc_1",
        JsonSupport.readTree(request.getBody().readUtf8()).get("encryptedWorldId").asText());
  }

  @Test
  void enterTravelWithMaxExperienceTime() throws Exception {
    ok(
        "{\"encryptedTravelId\":\"trvl_1\",\"encryptedWorldId\":\"enc_1\",\"mode\":1,"
            + "\"creationModel\":\"simple\",\"playUrl\":null,\"firstFrame\":\"https://cdn/f.jpg\","
            + "\"rtcConfig\":{\"channelId\":\"ch\",\"appId\":\"app\",\"token\":\"tok\","
            + "\"userId\":\"user_1\"},\"version\":\"wanderV2\",\"aspectRatio\":null,"
            + "\"noStreamAutoEndTimeoutSec\":30,\"maxExperienceTimeSec\":90}");
    EnterTravelResult result =
        client
            .happyoyster()
            .adventure()
            .enterTravel(
                EnterTravelParams.builder().ticket("tk_1").maxExperienceTimeSec(90).build());
    assertEquals("trvl_1", result.getEncryptedTravelId());
    assertEquals("ch", result.getRtcConfig().getChannelId());
    assertEquals("user_1", result.getRtcConfig().getUserId());
    assertEquals("wanderV2", result.getVersion());
    assertEquals(Integer.valueOf(90), result.getMaxExperienceTimeSec());
    JsonNode body = JsonSupport.readTree(server.takeRequest().getBody().readUtf8());
    assertEquals("tk_1", body.get("ticket").asText());
    assertEquals(90, body.get("maxExperienceTimeSec").asInt());
    assertTrue(body.get("maxExperienceTimeSec").isInt());
  }

  @Test
  void enterTravelTicketOnlyOmitsMaxExperienceTime() throws Exception {
    ok(
        "{\"encryptedTravelId\":\"trvl_2\",\"encryptedWorldId\":\"enc_1\",\"mode\":1,"
            + "\"creationModel\":\"simple\",\"playUrl\":null,\"firstFrame\":null,"
            + "\"rtcConfig\":null,\"version\":\"wanderV2\",\"aspectRatio\":null,"
            + "\"noStreamAutoEndTimeoutSec\":30,\"maxExperienceTimeSec\":60}");
    client.happyoyster().adventure().enterTravel("tk_2");
    RecordedRequest request = server.takeRequest();
    assertEquals(PREFIX + "/travels/enter-travel", request.getPath());
    JsonNode body = JsonSupport.readTree(request.getBody().readUtf8());
    assertEquals("tk_2", body.get("ticket").asText());
    assertFalse(body.has("maxExperienceTimeSec"));
  }

  @Test
  void getTravelStatusHeartbeatQuery() throws Exception {
    ok(
        "{\"encryptedTravelId\":\"trvl_1\",\"status\":\"running\",\"rtcStatus\":\"PUSHING\","
            + "\"updateTime\":\"2026-06-04T00:02:00Z\",\"userInstructions\":null,\"chapters\":null,"
            + "\"characterActions\":[\"dash\",\"jump\"],\"environmentActions\":[\"ride_horse\"]}");
    assertEquals(
        "running",
        client
            .happyoyster()
            .adventure()
            .getTravelStatus("trvl_1", "PLAYING", 1788940800000L)
            .getStatus());
    assertEquals(
        PREFIX
            + "/travels/status?encryptedTravelId=trvl_1&clientStreamStatus=PLAYING"
            + "&clientStreamStatusTimeMs=1788940800000",
        server.takeRequest().getPath());
  }

  @Test
  void endTravelWithFailCodeAndUserAgent() throws Exception {
    ok(
        "{\"encryptedTravelId\":\"trvl_1\",\"status\":\"failed\",\"errorCode\":\"TRAVEL_NO_STREAM_AUTO_END\",\"errorMessage\":\"Something"
            + " went wrong.\",\"endedAt\":\"2026-06-04T00:03:00Z\",\"durationSec\":null}");
    assertEquals(
        "TRAVEL_NO_STREAM_AUTO_END",
        client
            .happyoyster()
            .adventure()
            .endTravel(
                EndTravelParams.builder()
                    .encryptedTravelId("trvl_1")
                    .failCode("TRAVEL_NO_STREAM_AUTO_END")
                    .userAgent("java-sdk/test")
                    .build())
            .getErrorCode());
    RecordedRequest request = server.takeRequest();
    assertEquals(PREFIX + "/travels/end", request.getPath());
    JsonNode body = JsonSupport.readTree(request.getBody().readUtf8());
    assertEquals("trvl_1", body.get("encryptedTravelId").asText());
    assertEquals("TRAVEL_NO_STREAM_AUTO_END", body.get("failCode").asText());
    assertEquals("java-sdk/test", body.get("userAgent").asText());
  }

  @Test
  void getWorldDetailMapsSuperset() throws Exception {
    ok(
        "{\"encryptedWorldId\":\"enc_1\",\"name\":\"Valley\",\"status\":\"ready\",\"mode\":1,"
            + "\"creationModel\":\"simple\",\"prompt\":\"p\",\"eventStyle\":null,"
            + "\"perspective\":\"first_person\",\"uploadMode\":\"first_frame\",\"resolution\":null,"
            + "\"aspectRatio\":null,\"layout\":null,\"narrative\":null,\"refWorldId\":null,"
            + "\"firstFrameImage\":{\"url\":\"https://cdn/f.jpg\",\"referenceType\":\"default\"},"
            + "\"inputImages\":null,\"sceneImage\":null,\"roleImage\":null,\"scenePrompt\":null,"
            + "\"rolePrompt\":null,\"scriptList\":null,\"previewUrl\":null,"
            + "\"createdAt\":\"2026-06-03T10:00:00Z\",\"updatedAt\":\"2026-06-03T10:05:00Z\"}");
    assertEquals(
        "first_person", client.happyoyster().adventure().getWorld("enc_1").getPerspective());
    assertEquals(PREFIX + "/worlds/detail?encryptedWorldId=enc_1", server.takeRequest().getPath());
  }

  @Test
  void listWorldsQueryAndPagination() throws Exception {
    ok(
        "{\"items\":[{\"encryptedWorldId\":\"enc_1\",\"name\":\"Valley\",\"status\":\"ready\","
            + "\"mode\":1,\"previewUrl\":null,\"perspective\":\"first_person\","
            + "\"creationModel\":\"simple\",\"uploadMode\":\"first_frame\","
            + "\"createdAt\":\"2026-06-03T10:00:00Z\"}],"
            + "\"pagination\":{\"page\":2,\"pageSize\":50,\"total\":120,\"hasMore\":true}}");
    WorldPage page =
        client
            .happyoyster()
            .adventure()
            .listWorlds(WorldListParams.builder().page(2).pageSize(50).status("ready").build());
    assertEquals(1, page.getItems().size());
    assertEquals(Integer.valueOf(50), page.getPagination().getPageSize());
    assertEquals(Long.valueOf(120), page.getPagination().getTotal());
    assertTrue(page.getPagination().getHasMore());
    assertEquals(
        PREFIX + "/worlds?page=2&pageSize=50&status=ready", server.takeRequest().getPath());
  }

  @Test
  void deleteWorldPostsToDeletePath() throws Exception {
    ok("{\"encryptedWorldId\":\"enc_gone\",\"deleted\":false}");
    assertFalse(client.happyoyster().adventure().deleteWorld("enc_gone").getDeleted());
    RecordedRequest request = server.takeRequest();
    assertEquals("POST", request.getMethod());
    assertEquals(PREFIX + "/worlds/delete", request.getPath());
    assertEquals(
        "enc_gone",
        JsonSupport.readTree(request.getBody().readUtf8()).get("encryptedWorldId").asText());
  }

  @Test
  void listTravelsFiltersAndFailedEntry() throws Exception {
    ok(
        "{\"items\":[{\"encryptedTravelId\":\"trvl_f\",\"status\":\"failed\",\"mode\":1,"
            + "\"encryptedWorldId\":\"enc_1\",\"durationSec\":null,"
            + "\"createdAt\":\"2026-06-03T12:00:00Z\",\"endedAt\":\"2026-06-03T12:00:05Z\","
            + "\"errorCode\":\"TRAVEL_SESSION_INIT_FAILED\","
            + "\"errorMessage\":\"Failed to allocate inference resources.\"}],"
            + "\"pagination\":{\"page\":1,\"pageSize\":20,\"total\":1,\"hasMore\":false}}");
    TravelPage page =
        client
            .happyoyster()
            .adventure()
            .listTravels(
                TravelListParams.builder().status("failed").encryptedWorldId("enc_1").build());
    assertEquals("TRAVEL_SESSION_INIT_FAILED", page.getItems().get(0).getErrorCode());
    assertEquals(
        PREFIX + "/travels?status=failed&encryptedWorldId=enc_1", server.takeRequest().getPath());
  }

  @Test
  void getTravelArtifactsVariants() throws Exception {
    ok(
        "{\"encryptedTravelId\":\"trvl_1\",\"composeStatus\":\"partial\",\"video\":{"
            + "\"original\":{\"url\":\"https://cdn/raw.mp4\",\"status\":\"ready\","
            + "\"resolution\":\"720p\",\"durationSec\":90},"
            + "\"withWatermark\":{\"url\":null,\"status\":\"processing\",\"resolution\":null,"
            + "\"durationSec\":null},"
            + "\"withInstruction\":{\"url\":\"https://cdn/overlay.mp4\",\"status\":\"ready\","
            + "\"resolution\":null,\"durationSec\":90},"
            + "\"withInstructionAndWatermark\":{\"url\":null,\"status\":\"unavailable\","
            + "\"resolution\":null,\"durationSec\":null}}}");
    assertEquals(
        "partial",
        client.happyoyster().adventure().getTravelArtifacts("trvl_1").getComposeStatus());
    assertEquals(
        PREFIX + "/travels/artifacts?encryptedTravelId=trvl_1", server.takeRequest().getPath());
  }

  @Test
  void blankIdsRejectedBeforeIo() {
    ok("{\"encryptedWorldId\":\"enc_x\",\"status\":\"ready\",\"firstFrame\":null}");
    assertThrows(
        IllegalArgumentException.class,
        () -> client.happyoyster().adventure().getWorldBuildStatus(" "));
    assertThrows(
        IllegalArgumentException.class, () -> client.happyoyster().adventure().getTicket(null));
    assertThrows(
        IllegalArgumentException.class, () -> client.happyoyster().adventure().enterTravel(""));
    assertThrows(
        IllegalArgumentException.class,
        () -> client.happyoyster().adventure().getTravelStatus(null));
    assertThrows(
        IllegalArgumentException.class, () -> client.happyoyster().adventure().endTravel(" "));
    assertThrows(
        IllegalArgumentException.class, () -> client.happyoyster().adventure().getWorld(""));
    assertThrows(
        IllegalArgumentException.class, () -> client.happyoyster().adventure().deleteWorld(null));
    assertThrows(
        IllegalArgumentException.class,
        () -> client.happyoyster().adventure().getTravelArtifacts(""));
    assertEquals(0, server.getRequestCount());
  }

  @Test
  void createWorldDefaultsToZeroRetries() {
    assertDefaultsToZeroRetries(
        () -> client.happyoyster().adventure().createWorld(createParams().build()));
  }

  @Test
  void getTicketDefaultsToZeroRetries() {
    assertDefaultsToZeroRetries(() -> client.happyoyster().adventure().getTicket("enc_1"));
  }

  @Test
  void enterTravelDefaultsToZeroRetries() {
    assertDefaultsToZeroRetries(() -> client.happyoyster().adventure().enterTravel("tk_1"));
  }

  @Test
  void endTravelDefaultsToZeroRetries() {
    assertDefaultsToZeroRetries(() -> client.happyoyster().adventure().endTravel("trvl_1"));
  }

  @Test
  void deleteWorldDefaultsToZeroRetries() {
    assertDefaultsToZeroRetries(() -> client.happyoyster().adventure().deleteWorld("enc_1"));
  }

  @Test
  void createWorldHonorsExplicitMaxRetries() {
    useDefaultRetryClients();
    server.enqueue(unavailable());
    server.enqueue(unavailable());

    assertThrows(
        ServiceUnavailableException.class,
        () ->
            client
                .happyoyster()
                .adventure()
                .createWorld(
                    createParams().build(), RequestOptions.builder().maxRetries(1).build()));

    assertEquals(2, server.getRequestCount());
  }

  @Test
  void asyncCreateWorldDefaultsToZeroRetries() {
    useDefaultRetryClients();
    server.enqueue(unavailable());
    server.enqueue(unavailable());
    server.enqueue(unavailable());

    ExecutionException error =
        assertThrows(
            ExecutionException.class,
            () ->
                asyncClient
                    .happyoyster()
                    .adventure()
                    .createWorld(createParams().build())
                    .get(10, TimeUnit.SECONDS));

    assertTrue(error.getCause() instanceof ServiceUnavailableException);
    assertEquals(1, server.getRequestCount());
  }

  @Test
  void getRequestKeepsConfiguredRetries() {
    useDefaultRetryClients();
    server.enqueue(unavailable());
    ok("{\"encryptedWorldId\":\"enc_1\",\"status\":\"ready\",\"firstFrame\":null}");

    assertEquals(
        "ready", client.happyoyster().adventure().getWorldBuildStatus("enc_1").getStatus());

    assertEquals(2, server.getRequestCount());
  }

  @Test
  void zeroRetriesDisableOkHttpConnectionReplay() {
    useDefaultRetryClients();
    server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST));
    ok("{\"encryptedWorldId\":\"enc_1\",\"status\":\"generating\",\"firstFrame\":null}");

    assertThrows(
        ApiConnectionException.class,
        () -> client.happyoyster().adventure().createWorld(createParams().build()));

    assertEquals(1, server.getRequestCount());
  }

  @Test
  void explicitRetryAllowsOkHttpConnectionRecovery() {
    useDefaultRetryClients();
    server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST));
    ok("{\"encryptedWorldId\":\"enc_1\",\"status\":\"generating\",\"firstFrame\":null}");

    assertEquals(
        "enc_1",
        client
            .happyoyster()
            .adventure()
            .createWorld(createParams().build(), RequestOptions.builder().maxRetries(1).build())
            .getEncryptedWorldId());

    assertEquals(2, server.getRequestCount());
  }

  @Test
  void asyncTwinsAndErrorViaFuture() throws Exception {
    ok("{\"encryptedWorldId\":\"enc_a\",\"status\":\"generating\",\"firstFrame\":null}");
    assertEquals(
        "enc_a",
        asyncClient
            .happyoyster()
            .adventure()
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
                    .adventure()
                    .createWorld(createParams().build())
                    .get(5, TimeUnit.SECONDS));
    assertTrue(e.getCause() instanceof ApiStatusException);
    assertEquals("400000", ((ApiStatusException) e.getCause()).getCode());
  }
}
