// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.applications.agentstudio.sandbox.BailianSandboxClient;
import com.alibaba.dashscope.applications.agentstudio.sandbox.SandboxApiException;
import com.alibaba.dashscope.applications.agentstudio.sandbox.SandboxCreateRequest;
import com.alibaba.dashscope.applications.agentstudio.sandbox.SandboxHandle;
import com.alibaba.dashscope.applications.agentstudio.sandbox.SandboxWebUi;
import com.alibaba.dashscope.applications.agentstudio.sandbox.SandboxesClient;
import com.alibaba.dashscope.applications.agentstudio.sandbox.agent.EventSubscription;
import com.alibaba.dashscope.applications.agentstudio.sandbox.agent.LaunchRequest;
import com.alibaba.dashscope.applications.agentstudio.sandbox.agent.ModelConfig;
import com.alibaba.dashscope.applications.agentstudio.sandbox.agent.OperationHandle;
import com.alibaba.dashscope.applications.agentstudio.sandbox.agent.TurnHandle;
import com.alibaba.dashscope.applications.agentstudio.sandbox.agent.TurnResult;
import com.alibaba.dashscope.applications.agentstudio.sandbox.template.OfficialImage;
import com.alibaba.dashscope.applications.agentstudio.sandbox.template.TemplateCreateRequest;
import com.alibaba.dashscope.applications.agentstudio.sandbox.template.TemplateFile;
import com.alibaba.dashscope.applications.agentstudio.sandbox.template.TemplateInfo;
import com.alibaba.dashscope.applications.agentstudio.sandbox.template.TemplateUpdateRequest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Public Sandbox APIs exercised over HTTP; no real Sandbox or model is required. */
class SandboxMockTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String SANDBOX = "/api/v1/agentstudio/sandbox";
  private static final String AGENT = "/api/v1/agentstudio/agent-runtime";
  private static final String INSTANCE =
      "{\"sandboxID\":\"sbx-1\",\"templateID\":\"tpl-1\","
          + "\"envdUrl\":\"https://envd.example\",\"envdAccessToken\":\"private-envd\"}";
  private MockWebServer server;
  private BailianSandboxClient client;
  @TempDir Path temporary;

  @BeforeEach
  void setUp() throws IOException {
    server = new MockWebServer();
    server.start();
    client =
        BailianSandboxClient.builder()
            .baseUrl(server.url("/").toString())
            .apiKey("platform-key")
            .requestTimeout(Duration.ofSeconds(5))
            .build();
  }

  @AfterEach
  void tearDown() throws IOException {
    client.close();
    server.shutdown();
  }

  @Test
  void enumUsesCurrentCatalogVersionOnEveryCreation() throws Exception {
    for (String version : new String[] {"first", "replacement"}) {
      String image = "registry.example/browser:" + version;
      json("{\"imageName\":\"browser\",\"imageUrl\":\"" + image + "\"}");
      json("{\"templateID\":\"tpl-1\",\"buildID\":\"build-1\"}");
      TemplateInfo template =
          client
              .templates()
              .create(
                  TemplateCreateRequest.builder()
                      .image(OfficialImage.BROWSER)
                      .name("catalog-test")
                      .cpuCount(1)
                      .memoryMB(2048)
                      .build());
      take("GET", SANDBOX + "/images/browser");
      JsonNode body = body(take("POST", SANDBOX + "/v3/templates"));
      assertEquals(image, body.path("fromImage").asText());
      assertEquals("browser", body.path("imageName").asText());
      assertEquals("tpl-1", template.id());
      assertEquals("build-1", template.buildId());
    }
  }

  @Test
  void managedTemplateUpdateKeepsExplicitHarnessAndTypedBuild() throws Exception {
    json(
        "{\"templateID\":\"tpl-1\",\"templateName\":\"更新模板\",\"version\":2,"
            + "\"builds\":[{\"buildID\":\"build-2\",\"status\":\"ready\"}]}");
    TemplateInfo updated =
        client
            .templates()
            .update(
                "tpl-1", TemplateUpdateRequest.builder().name("更新模板").harnessType("dsh").build());
    assertEquals(
        "dsh", body(take("PUT", SANDBOX + "/templates/tpl-1")).path("harnessType").asText());
    assertEquals("更新模板", updated.name());
    assertEquals(Integer.valueOf(2), updated.version());
    assertEquals("ready", updated.builds().get(0).status());
  }

  @Test
  void createSerializesTimeoutAndMetadataAndRedactsConnection() throws Exception {
    json(INSTANCE);
    SandboxHandle sandbox =
        client
            .sandboxes()
            .create(
                SandboxCreateRequest.builder()
                    .templateId("tpl-1")
                    .timeout(Duration.ofMinutes(10))
                    .metadata(Collections.singletonMap("purpose", "测试"))
                    .build());
    JsonNode body = body(take("POST", SANDBOX + "/sandboxes"));
    assertEquals(600, body.path("timeout").asInt());
    assertEquals("测试", body.at("/metadata/purpose").asText());
    assertEquals("sbx-1", sandbox.id());
    assertEquals("private-envd", sandbox.connection().envdAccessToken());
    assertFalse(sandbox.connection().toString().contains("private-envd"));
  }

  @Test
  void connectOmitsUnsetTimeoutAndUsesSecondsWhenProvided() throws Exception {
    json(INSTANCE);
    client.sandboxes().connect("sbx-1");
    assertEquals(0, body(take("POST", SANDBOX + "/sandboxes/sbx-1/connect")).size());
    json(INSTANCE);
    client
        .sandboxes()
        .connect("sbx-1", new SandboxesClient.ConnectionOptions(Duration.ofMinutes(5)));
    JsonNode body = body(take("POST", SANDBOX + "/sandboxes/sbx-1/connect"));
    assertEquals(300, body.path("timeout").asInt());
    assertFalse(body.has("lifetime"));
  }

  @Test
  void modelConfigurationNeverFallsBackToPlatformKeyOrUrl() throws Exception {
    LaunchRequest[] requests = {
      LaunchRequest.image(OfficialImage.DEEPSEEK_HARNESS).build(),
      LaunchRequest.image(OfficialImage.DEEPSEEK_HARNESS)
          .modelConfig(ModelConfig.builder().baseUrl("https://model.example/v1").build())
          .build()
    };
    for (int i = 0; i < requests.length; i++) {
      json("{\"data\":{\"instance_id\":\"ai-1\",\"operation_id\":\"op-1\"}}");
      assertEquals("op-1", client.agents().launchAsync(requests[i]).operationId());
      JsonNode body = body(take("POST", AGENT + "/instances"));
      assertEquals("deepseek-harness", body.path("image_name").asText());
      assertFalse(body.toString().contains("platform-key"));
      assertFalse(body.toString().contains(server.url("/").toString()));
      if (i == 0) assertFalse(body.has("model_config"));
      else {
        assertEquals("https://model.example/v1", body.at("/model_config/base_url").asText());
        assertFalse(body.path("model_config").has("api_key"));
      }
    }
  }

  @Test
  void sessionSubmissionAndTurnResultUseTurnProtocol() throws Exception {
    json("{\"data\":{\"turn_id\":\"ar-1\"}}");
    TurnHandle turn = client.agents().session("as-1").submit("只计算7乘8");
    assertEquals(
        "只计算7乘8", body(take("POST", AGENT + "/sessions/as-1/turns")).at("/input/0/text").asText());
    json(
        "{\"data\":{\"turn_id\":\"ar-1\",\"status\":\"SUCCEEDED\","
            + "\"output\":[{\"type\":\"text\",\"text\":\"56\"}],\"stop_reason\":\"end_turn\"}}");
    TurnResult result = turn.get();
    take("GET", AGENT + "/turns/ar-1");
    assertEquals("ar-1", result.turnId());
    assertEquals("SUCCEEDED", result.status());
    assertEquals("56", result.text());
  }

  @Test
  void sseResumesAfterCursorAndPreservesChineseDelta() throws Exception {
    server.enqueue(
        new MockResponse()
            .setHeader("Content-Type", "text/event-stream")
            .setBody(
                "data: {\"turn_id\":\"ar-1\",\"sequence\":2,\"type\":\"message.delta\"}\n\n"
                    + "data:"
                    + " {\"turn_id\":\"ar-1\",\"sequence\":3,\"type\":\"message.delta\",\"payload\":{\"delta\":\"你好\"}}\n\n"
                    + "data:"
                    + " {\"turn_id\":\"ar-1\",\"sequence\":4,\"type\":\"turn.completed\"}\n\n"));
    List<JsonNode> events = new ArrayList<>();
    try (EventSubscription stream = client.agents().turn("ar-1").subscribe(2, events::add)) {
      stream.completion().toCompletableFuture().get(5, TimeUnit.SECONDS);
      assertEquals(4, stream.lastSequence());
    }
    assertEquals(2, events.size());
    assertEquals("你好", events.get(0).at("/payload/delta").asText());
    assertEquals(
        "text/event-stream",
        take("GET", AGENT + "/turns/ar-1/events?after_seq=2").getHeader("Accept"));
    assertEquals(1, server.getRequestCount());
  }

  @Test
  void httpFailurePreservesStatusCodeAndRequestId() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(409)
            .setHeader("x-request-id", "req-1")
            .setBody("{\"error\":{\"code\":\"TEMPLATE_IN_USE\",\"message\":\"模板仍有实例\"}}"));
    SandboxApiException error =
        assertThrows(SandboxApiException.class, () -> client.templates().delete("tpl-1"));
    take("DELETE", SANDBOX + "/templates/tpl-1");
    assertEquals(409, error.httpStatus());
    assertEquals("TEMPLATE_IN_USE", error.code());
    assertEquals("req-1", error.requestId());
  }

  @Test
  void releaseWaitsForTypedOperationCompletion() throws Exception {
    json("{\"data\":{\"operation_id\":\"op-1\"}}");
    OperationHandle release = client.agents().release("ai-1");
    take("DELETE", AGENT + "/instances/ai-1");
    json(
        "{\"data\":{\"operation_id\":\"op-1\",\"instance_id\":\"ai-1\",\"status\":\"SUCCEEDED\"}}");
    assertEquals("SUCCEEDED", release.awaitInfo(Duration.ofSeconds(2)).status());
    take("GET", AGENT + "/operations/op-1");
  }

  @Test
  void templateFileMultipartPreservesChineseFilenameAndContent() throws Exception {
    Path file = temporary.resolve("配置.json");
    Files.write(file, "中文配置".getBytes(StandardCharsets.UTF_8));
    json("{\"id\":\"file-1\",\"filename\":\"配置.json\",\"status\":\"checking\"}");
    TemplateFile uploaded = client.templateFiles().upload(file);
    RecordedRequest request = take("POST", "/api/v1/agentstudio/files");
    assertTrue(request.getHeader("Content-Type").startsWith("multipart/form-data; boundary="));
    String multipart = request.getBody().readUtf8();
    assertTrue(multipart.contains("filename=\"配置.json\""));
    assertTrue(multipart.contains("sandbox_template"));
    assertTrue(multipart.contains("中文配置"));
    assertEquals("file-1", uploaded.id());
    assertEquals("checking", uploaded.status());
  }

  @Test
  void webUiOptionsDefaultToPairingAndKeepExplicitReuseChoice() {
    SandboxWebUi.Options defaults = new SandboxWebUi.Options(null, null, null, null, null);
    assertTrue(defaults.autoPairOpenClaw());
    SandboxWebUi.Options reused =
        new SandboxWebUi.Options("sbx-1", "tpl-1", null, null, null, null, null, false);
    assertFalse(reused.autoPairOpenClaw());
    assertEquals("sbx-1", reused.sandboxId());
    assertEquals("tpl-1", reused.readyTemplateId());
  }

  private void json(String body) {
    server.enqueue(new MockResponse().setHeader("Content-Type", "application/json").setBody(body));
  }

  private RecordedRequest take(String method, String path) throws InterruptedException {
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertNotNull(request);
    assertEquals(method, request.getMethod());
    assertEquals(path, request.getPath());
    assertEquals("Bearer platform-key", request.getHeader("Authorization"));
    return request;
  }

  private static JsonNode body(RecordedRequest request) throws IOException {
    return JSON.readTree(request.getBody().readUtf8());
  }
}
