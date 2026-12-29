// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.errors.ApiStatusException;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.happyoyster.DirectingWorldCreateParams;
import com.alibaba.dashscope.types.happyoyster.ImageRef;
import com.alibaba.dashscope.types.happyoyster.InstructParams;
import com.alibaba.dashscope.types.happyoyster.RewindParams;
import com.alibaba.dashscope.types.happyoyster.ScriptList;
import com.alibaba.dashscope.types.happyoyster.UpdateScriptParams;
import com.alibaba.dashscope.types.happyoyster.WorldDetail;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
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
class DirectingMockTest {
  private static final String PREFIX = "/api/v2/apps/happyoyster-1.0-directing/openapi/v1";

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
            .setHeader("x-request-id", "rid-dir")
            .setBody("{\"code\":0,\"message\":null,\"data\":" + dataJson + "}"));
  }

  private static DirectingWorldCreateParams.Builder simpleParams() {
    return DirectingWorldCreateParams.builder()
        .resolution("720p")
        .prompt("a detective story in the rain");
  }

  private static ScriptList script() {
    return ScriptList.builder()
        .synopsis("a short heist")
        .videoTitle("My Film")
        .subjects(
            Arrays.asList(
                ScriptList.Subject.builder()
                    .label("[character_1]")
                    .name("Ada")
                    .type("character")
                    .refImage(ImageRef.builder().url("https://example.com/ada.png").build())
                    .gender("female")
                    .appearance("short hair, red coat")
                    .voice("calm alto")
                    .build()))
        .acts(
            Arrays.asList(
                ScriptList.Act.builder()
                    .turn(1)
                    .content("opening shot")
                    .cameraType("Static")
                    .shotSize("Wide")
                    .cut("long-take")
                    .build(),
                ScriptList.Act.builder()
                    .turn(2)
                    .content("the chase")
                    .cameraType("Tracking")
                    .shotSize("Medium")
                    .cut("hard-cut")
                    .build()))
        .build();
  }

  @Test
  void createSimpleBody() throws Exception {
    ok("{\"encryptedWorldId\":\"enc_1\",\"status\":\"generating\",\"firstFrame\":null}");
    client
        .happyoyster()
        .directing()
        .createWorld(
            simpleParams()
                .eventStyle("dramatic")
                .layout("Fast")
                .narrative("Dramatic")
                .refWorldId("enc_0")
                .firstFrameImage(ImageRef.builder().url("https://example.com/f.png").build())
                .inputImages(
                    Arrays.asList(ImageRef.builder().url("https://example.com/i.png").build()))
                .build());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("POST", request.getMethod());
    assertEquals(PREFIX + "/worlds", request.getPath());
    JsonNode body = JsonSupport.readTree(request.getBody().readUtf8());
    assertEquals("720p", body.get("resolution").asText());
    assertEquals("a detective story in the rain", body.get("prompt").asText());
    assertEquals("dramatic", body.get("eventStyle").asText());
    assertEquals("Fast", body.get("layout").asText());
    assertEquals("Dramatic", body.get("narrative").asText());
    assertEquals("enc_0", body.get("refWorldId").asText());
    assertEquals("https://example.com/f.png", body.get("firstFrameImage").get("url").asText());
    assertEquals("https://example.com/i.png", body.get("inputImages").get(0).get("url").asText());
    assertFalse(body.has("creationModel")); // server default simple; SDK omits unset optional
    assertFalse(body.has("scriptList"));
  }

  @Test
  void createScriptListBody() throws Exception {
    ok("{\"encryptedWorldId\":\"enc_2\",\"status\":\"generating\",\"firstFrame\":null}");
    client
        .happyoyster()
        .directing()
        .createWorld(
            DirectingWorldCreateParams.builder()
                .resolution("480p")
                .creationModel("scriptlist")
                .firstFrameImage(ImageRef.builder().url("https://example.com/f.png").build())
                .scriptList(script())
                .build());
    JsonNode body =
        JsonSupport.readTree(server.takeRequest(5, TimeUnit.SECONDS).getBody().readUtf8());
    assertEquals("scriptlist", body.get("creationModel").asText());
    assertEquals("https://example.com/f.png", body.get("firstFrameImage").get("url").asText());
    JsonNode script = body.get("scriptList");
    assertEquals("a short heist", script.get("synopsis").asText());
    assertEquals("My Film", script.get("videoTitle").asText());
    assertFalse(script.has("scene")); // NON_NULL: unset optional members are omitted
    JsonNode subject = script.get("subjects").get(0);
    assertEquals("[character_1]", subject.get("label").asText());
    assertEquals("Ada", subject.get("name").asText());
    assertEquals("character", subject.get("type").asText());
    assertEquals("https://example.com/ada.png", subject.get("refImage").get("url").asText());
    assertEquals("female", subject.get("gender").asText());
    assertEquals(2, script.get("acts").size());
    JsonNode act = script.get("acts").get(0);
    assertEquals(1, act.get("turn").asInt());
    assertEquals("opening shot", act.get("content").asText());
    assertEquals("Static", act.get("cameraType").asText());
    assertEquals("Wide", act.get("shotSize").asText());
    assertEquals("long-take", act.get("cut").asText());
    assertEquals("Tracking", script.get("acts").get(1).get("cameraType").asText());
    // simple-only fields never ride a scriptlist body
    assertFalse(body.has("prompt"));
    assertFalse(body.has("eventStyle"));
    assertFalse(body.has("layout"));
    assertFalse(body.has("narrative"));
    assertFalse(body.has("inputImages"));
  }

  @Test
  void createValidationRejectsBeforeIo() {
    ok("{\"encryptedWorldId\":\"enc_x\",\"status\":\"generating\",\"firstFrame\":null}");
    assertThrows(
        IllegalArgumentException.class, () -> client.happyoyster().directing().createWorld(null));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            client
                .happyoyster()
                .directing()
                .createWorld(DirectingWorldCreateParams.builder().prompt("p").build()));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            client
                .happyoyster()
                .directing()
                .createWorld(DirectingWorldCreateParams.builder().resolution("480p").build()));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            client
                .happyoyster()
                .directing()
                .createWorld(
                    DirectingWorldCreateParams.builder()
                        .resolution("480p")
                        .creationModel("scriptlist")
                        .firstFrameImage(
                            ImageRef.builder().url("https://example.com/f.png").build())
                        .build()));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            client
                .happyoyster()
                .directing()
                .createWorld(
                    DirectingWorldCreateParams.builder()
                        .resolution("480p")
                        .creationModel("scriptlist")
                        .scriptList(script())
                        .build()));
    assertEquals(0, server.getRequestCount());
  }

  @Test
  void pauseTravel() throws Exception {
    ok("{\"encryptedTravelId\":\"trvl_1\",\"status\":\"paused\"}");
    assertEquals("paused", client.happyoyster().directing().pauseTravel("trvl_1").getStatus());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("POST", request.getMethod());
    assertEquals(PREFIX + "/travels/pause", request.getPath());
    JsonNode body = JsonSupport.readTree(request.getBody().readUtf8());
    assertEquals("trvl_1", body.get("encryptedTravelId").asText());
    assertFalse(body.has("userAgent")); // surface takes travelId only (ledger ruling)
  }

  @Test
  void resumeTravel() throws Exception {
    ok("{\"encryptedTravelId\":\"trvl_1\",\"status\":\"running\"}");
    assertEquals("running", client.happyoyster().directing().resumeTravel("trvl_1").getStatus());
    assertEquals(PREFIX + "/travels/resume", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void rewindTravel() throws Exception {
    ok(
        "{\"encryptedTravelId\":\"trvl_1\",\"status\":\"running\","
            + "\"resumedAtSec\":84.0,\"actualRewindToSec\":84.0}");
    com.alibaba.dashscope.types.happyoyster.RewindResult result =
        client
            .happyoyster()
            .directing()
            .rewindTravel(
                RewindParams.builder()
                    .encryptedTravelId("trvl_1")
                    .rewindToSec(84.0)
                    .userAgent("sdk-test")
                    .build());
    assertEquals("running", result.getStatus());
    assertEquals(84.0, result.getResumedAtSec(), 0.0001);
    assertEquals(84.0, result.getActualRewindToSec(), 0.0001);
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals(PREFIX + "/travels/rewind", request.getPath());
    JsonNode body = JsonSupport.readTree(request.getBody().readUtf8());
    assertEquals("trvl_1", body.get("encryptedTravelId").asText());
    assertEquals(84.0, body.get("rewindToSec").asDouble(), 0.0001);
    assertEquals("sdk-test", body.get("userAgent").asText());
  }

  @Test
  void sendInstruct() throws Exception {
    ok("{\"encryptedTravelId\":\"trvl_1\",\"content\":\"turn left\",\"accepted\":true}");
    com.alibaba.dashscope.types.happyoyster.InstructResult result =
        client
            .happyoyster()
            .directing()
            .sendInstruct(
                InstructParams.builder()
                    .encryptedTravelId("trvl_1")
                    .content("turn left")
                    .clientRequestId("req-1")
                    .userAgent("sdk-test")
                    .build());
    assertTrue(result.getAccepted());
    assertEquals("turn left", result.getContent());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals(PREFIX + "/travels/instruct", request.getPath());
    JsonNode body = JsonSupport.readTree(request.getBody().readUtf8());
    assertEquals("turn left", body.get("content").asText());
    assertEquals("req-1", body.get("clientRequestId").asText());
    assertEquals("sdk-test", body.get("userAgent").asText());
    // convenience overload omits the idempotency key
    ok("{\"encryptedTravelId\":\"trvl_1\",\"content\":\"go\",\"accepted\":true}");
    client.happyoyster().directing().sendInstruct("trvl_1", "go");
    JsonNode second =
        JsonSupport.readTree(server.takeRequest(5, TimeUnit.SECONDS).getBody().readUtf8());
    assertEquals("go", second.get("content").asText());
    assertFalse(second.has("clientRequestId"));
  }

  @Test
  void updateScript() throws Exception {
    List<ScriptList.Act> acts = new ArrayList<>();
    for (int i = 1; i <= 45; i++) {
      acts.add(ScriptList.Act.builder().turn(i).content("act " + i).build());
    }
    ok("{\"encryptedTravelId\":\"trvl_1\",\"accepted\":true,\"turnCount\":45}");
    com.alibaba.dashscope.types.happyoyster.UpdateScriptResult result =
        client
            .happyoyster()
            .directing()
            .updateScript(
                UpdateScriptParams.builder()
                    .encryptedTravelId("trvl_1")
                    .scriptList(ScriptList.builder().acts(acts).build())
                    .build());
    assertTrue(result.getAccepted());
    assertEquals(45, result.getTurnCount().intValue());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals(PREFIX + "/travels/update-script", request.getPath());
    JsonNode body = JsonSupport.readTree(request.getBody().readUtf8());
    JsonNode sentActs = body.get("scriptList").get("acts");
    assertEquals(45, sentActs.size());
    assertEquals(1, sentActs.get(0).get("turn").asInt());
    assertEquals(45, sentActs.get(44).get("turn").asInt());
    assertEquals("act 45", sentActs.get(44).get("content").asText());
  }

  @Test
  void getWorldDetailEchoesScriptList() throws Exception {
    ok(
        "{\"encryptedWorldId\":\"enc_1\",\"name\":\"My Film\",\"status\":\"ready\",\"mode\":2,"
            + "\"creationModel\":\"scriptlist\",\"resolution\":\"480p\","
            + "\"scriptList\":{\"synopsis\":\"a short heist\",\"videoTitle\":\"My Film\","
            + "\"acts\":[{\"turn\":1,\"content\":\"opening shot\",\"cameraType\":\"Static\","
            + "\"shotSize\":\"Medium\",\"cut\":\"long-take\"}]}}");
    WorldDetail detail = client.happyoyster().directing().getWorld("enc_1");
    assertEquals(
        PREFIX + "/worlds/detail?encryptedWorldId=enc_1",
        server.takeRequest(5, TimeUnit.SECONDS).getPath());
    assertEquals(2, detail.getMode().intValue());
    assertEquals("a short heist", detail.getScriptList().getSynopsis());
    assertEquals("My Film", detail.getScriptList().getVideoTitle());
    assertEquals("Static", detail.getScriptList().getActs().get(0).getCameraType());
    assertEquals("Medium", detail.getScriptList().getActs().get(0).getShotSize());
  }

  @Test
  void asyncTwinsAndErrorViaFuture() throws Exception {
    ok("{\"encryptedTravelId\":\"trvl_1\",\"status\":\"paused\"}");
    assertEquals(
        "paused",
        asyncClient
            .happyoyster()
            .directing()
            .pauseTravel("trvl_1")
            .get(5, TimeUnit.SECONDS)
            .getStatus());
    // 403006 (scriptlist travel misusing instruct) is an unknown wire code: plain fallback
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setBody(
                "{\"code\":403006,\"message\":\"instruct is not supported for scriptlist"
                    + " travels\",\"data\":null}"));
    ExecutionException e =
        assertThrows(
            ExecutionException.class,
            () ->
                asyncClient
                    .happyoyster()
                    .directing()
                    .sendInstruct("trvl_1", "x")
                    .get(5, TimeUnit.SECONDS));
    assertTrue(e.getCause() instanceof ApiStatusException);
    assertEquals("403006", ((ApiStatusException) e.getCause()).getCode());
  }
}
