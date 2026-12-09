// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.applications.agentstudio.sandbox.BailianSandboxClient;
import com.alibaba.dashscope.applications.agentstudio.sandbox.SandboxApiException;
import com.alibaba.dashscope.applications.agentstudio.sandbox.SandboxInfo;
import com.alibaba.dashscope.applications.agentstudio.sandbox.SandboxWaitTimeoutException;
import com.alibaba.dashscope.applications.agentstudio.sandbox.SandboxesClient;
import com.alibaba.dashscope.applications.agentstudio.sandbox.agent.AgentHandle;
import com.alibaba.dashscope.applications.agentstudio.sandbox.agent.AgentInstanceInfo;
import com.alibaba.dashscope.applications.agentstudio.sandbox.agent.AgentPage;
import com.alibaba.dashscope.applications.agentstudio.sandbox.agent.AgentSessionInfo;
import com.alibaba.dashscope.applications.agentstudio.sandbox.agent.AgentTemplateConfig;
import com.alibaba.dashscope.applications.agentstudio.sandbox.agent.LaunchRequest;
import com.alibaba.dashscope.applications.agentstudio.sandbox.template.BuildStatus;
import com.alibaba.dashscope.applications.agentstudio.sandbox.template.OfficialImage;
import com.alibaba.dashscope.applications.agentstudio.sandbox.template.TemplateFile;
import com.alibaba.dashscope.applications.agentstudio.sandbox.template.TemplateFilesClient;
import com.alibaba.dashscope.applications.agentstudio.sandbox.template.TemplateInfo;
import com.alibaba.dashscope.applications.agentstudio.sandbox.template.TemplatesClient;
import com.alibaba.dashscope.applications.agentstudio.sandbox.template.UploadTicket;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okio.Buffer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junitpioneer.jupiter.SetSystemProperty;

/**
 * Sandbox CRUD, paging and wait paths over HTTP, complementing {@link SandboxMockTest}; no real
 * Sandbox, Node or model is required.
 */
class SandboxClientMockTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String SANDBOX = "/api/v1/agentstudio/sandbox";
  private static final String AGENT = "/api/v1/agentstudio/agent-runtime";
  private static final String FILES = "/api/v1/agentstudio/files";
  private static final String INSTANCE =
      "{\"sandboxID\":\"sbx-1\",\"templateID\":\"tpl-1\",\"state\":\"RUNNING\"}";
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
            .pollInterval(Duration.ofMillis(10))
            .build();
  }

  @AfterEach
  void tearDown() throws IOException {
    client.close();
    server.shutdown();
  }

  @Test
  @SetSystemProperty(key = "dashscope.region", value = "private-region")
  @SetSystemProperty(key = "dashscope.ws.ping.interval", value = "not-a-duration")
  void explicitSandboxEndpointIgnoresInferenceAndWebSocketSettings() throws Exception {
    try (BailianSandboxClient sandbox =
        BailianSandboxClient.builder()
            .baseUrl(server.url("/").toString())
            .apiKey("platform-key")
            .build()) {
      json("[]");
      sandbox.sandboxes().list();
      assertEquals(
          "Bearer platform-key", take("GET", SANDBOX + "/v2/sandboxes").getHeader("Authorization"));
    }
  }

  @Test
  void nativeApiRootsPreserveTheProxyPathWithoutDuplicatingApiV1() throws Exception {
    for (String prefix : new String[] {"/", "/gateway/"}) {
      for (String suffix :
          new String[] {
            "",
            "api/v1",
            "api/v1/",
            "compatible-mode/v1",
            "api/v1/agentstudio",
            SANDBOX.substring(1),
            AGENT.substring(1),
            FILES.substring(1)
          }) {
        try (BailianSandboxClient sandbox =
            BailianSandboxClient.builder()
                .baseUrl(server.url(prefix + suffix).toString())
                .apiKey("platform-key")
                .build()) {
          json("[]");
          sandbox.sandboxes().list();
          take("GET", prefix + SANDBOX.substring(1) + "/v2/sandboxes");
        }
      }
    }
  }

  @Test
  void sandboxListSerializesFiltersAndRejectsNonArray() throws Exception {
    json("[" + INSTANCE + "]");
    List<SandboxInfo> sandboxes =
        client.sandboxes().list(new SandboxesClient.Query("tpl-1", null, "RUNNING", 5));
    assertEquals(
        SANDBOX + "/v2/sandboxes?templateID=tpl-1&state=RUNNING&limit=5",
        take("GET", null).getPath());
    assertEquals(1, sandboxes.size());
    assertEquals("sbx-1", sandboxes.get(0).id());
    assertEquals("tpl-1", sandboxes.get(0).templateId());
    assertEquals("RUNNING", sandboxes.get(0).state());
    json("{\"oops\":true}");
    SandboxApiException error =
        assertThrows(SandboxApiException.class, () -> client.sandboxes().list());
    assertEquals("INVALID_RESPONSE", error.code());
    take("GET", SANDBOX + "/v2/sandboxes");
  }

  @Test
  void sandboxGetPauseResumeReleaseUsePublicId() throws Exception {
    json(INSTANCE);
    assertEquals("sbx-1", client.sandboxes().get("sbx-1").id());
    take("GET", SANDBOX + "/sandboxes/sbx-1");
    json("{}");
    client.sandboxes().pause("sbx-1");
    assertEquals(0, body(take("POST", SANDBOX + "/sandboxes/sbx-1/pause")).size());
    json(INSTANCE);
    assertEquals(
        "sbx-1",
        client
            .sandboxes()
            .resume("sbx-1", new SandboxesClient.ConnectionOptions(Duration.ofMinutes(2)))
            .id());
    assertEquals(
        120, body(take("POST", SANDBOX + "/sandboxes/sbx-1/resume")).path("timeout").asInt());
    server.enqueue(new MockResponse().setResponseCode(204));
    client.sandboxes().release("sbx-1");
    take("DELETE", SANDBOX + "/sandboxes/sbx-1");
  }

  @Test
  void templateListPagesGetAndDelete() throws Exception {
    json("[{\"templateID\":\"tpl-1\",\"templateName\":\"模板\",\"version\":2}]");
    List<TemplateInfo> templates = client.templates().list(2, 3);
    take("GET", SANDBOX + "/v2/templates?limit=2&pageNo=3");
    assertEquals("tpl-1", templates.get(0).id());
    assertEquals("模板", templates.get(0).name());
    assertEquals(Integer.valueOf(2), templates.get(0).version());
    json("{\"templateID\":\"tpl-1\",\"templateName\":\"模板\"}");
    assertEquals("tpl-1", client.templates().get("tpl-1").id());
    take("GET", SANDBOX + "/templates/tpl-1");
    server.enqueue(new MockResponse().setResponseCode(204));
    client.templates().delete("tpl-1");
    take("DELETE", SANDBOX + "/templates/tpl-1");
  }

  @Test
  void awaitReadyPollsUntilReadyAndKeepsLogs() throws Exception {
    String route = SANDBOX + "/templates/tpl-1/builds/build-1/status";
    json("{\"templateID\":\"tpl-1\",\"buildID\":\"build-1\",\"status\":\"building\"}");
    json(
        "{\"templateID\":\"tpl-1\",\"buildID\":\"build-1\",\"status\":\"ready\","
            + "\"logs\":[\"构建完成\"]}");
    BuildStatus status = client.templates().awaitReady("tpl-1", "build-1", Duration.ofSeconds(5));
    assertTrue(status.ready());
    assertEquals("构建完成", status.logs().get(0));
    take("GET", route);
    take("GET", route);
    assertEquals(2, server.getRequestCount());
  }

  @Test
  void awaitReadyTimesOutWithLastStatus() throws Exception {
    alwaysJson("{\"templateID\":\"tpl-1\",\"buildID\":\"build-1\",\"status\":\"building\"}");
    SandboxWaitTimeoutException timeout =
        assertThrows(
            SandboxWaitTimeoutException.class,
            () -> client.templates().awaitReady("tpl-1", "build-1", Duration.ofMillis(300)));
    assertEquals("tpl-1", timeout.resourceId());
    assertEquals("build-1", timeout.buildId());
    assertEquals("building", timeout.lastStatus());
  }

  @Test
  void awaitReadySurfacesBuildFailureWithReason() throws Exception {
    json(
        "{\"templateID\":\"tpl-1\",\"buildID\":\"build-1\",\"status\":\"error\","
            + "\"reason\":{\"code\":\"OOM\"}}");
    TemplatesClient.BuildFailedException failure =
        assertThrows(
            TemplatesClient.BuildFailedException.class,
            () -> client.templates().awaitReady("tpl-1", "build-1", Duration.ofSeconds(5)));
    assertEquals("TEMPLATE_BUILD_FAILED", failure.code());
    assertEquals("OOM", failure.buildStatus().reason().path("code").asText());
    take("GET", SANDBOX + "/templates/tpl-1/builds/build-1/status");
  }

  @Test
  void templateFileGetAwaitAndRejectedStatus() throws Exception {
    json("{\"id\":\"file-1\",\"filename\":\"a.txt\",\"status\":\"available\"}");
    TemplateFile file = client.templateFiles().get("file-1");
    take("GET", FILES + "/file-1");
    assertEquals("a.txt", file.filename());
    json("{\"id\":\"file-1\",\"status\":\"checking\"}");
    json("{\"id\":\"file-1\",\"status\":\"available\"}");
    assertEquals(
        "available",
        client.templateFiles().awaitAvailable("file-1", Duration.ofSeconds(5)).status());
    take("GET", FILES + "/file-1");
    take("GET", FILES + "/file-1");
    json("{\"id\":\"file-1\",\"status\":\"rejected\"}");
    SandboxApiException rejected =
        assertThrows(
            SandboxApiException.class,
            () -> client.templateFiles().awaitAvailable("file-1", Duration.ofSeconds(5)));
    assertEquals("FILE_REJECTED", rejected.code());
  }

  @Test
  void templateFileAwaitTimesOutWithLastStatus() throws Exception {
    alwaysJson("{\"id\":\"file-1\",\"status\":\"checking\"}");
    SandboxWaitTimeoutException timeout =
        assertThrows(
            SandboxWaitTimeoutException.class,
            () -> client.templateFiles().awaitAvailable("file-1", Duration.ofMillis(300)));
    assertEquals("file-1", timeout.resourceId());
    assertEquals("checking", timeout.lastStatus());
  }

  @Test
  void signedUploadPreparesPutsAndCompletesWithoutPlatformKey() throws Exception {
    Path file = temporary.resolve("数据.bin");
    Files.write(file, new byte[] {1, 2, 3, 4});
    json(
        "{\"id\":\"file-1\",\"status\":\"uploading\",\"upload_url\":\""
            + server.url("/signed-put")
            + "\"}");
    UploadTicket ticket =
        client
            .templateFiles()
            .prepareUpload(
                new TemplateFilesClient.UploadRequest("数据.bin", "application/octet-stream", 4L));
    JsonNode prepare = body(take("POST", FILES));
    assertEquals("数据.bin", prepare.path("filename").asText());
    assertEquals("sandbox_template", prepare.path("source").asText());
    assertEquals("application/octet-stream", prepare.path("mime_type").asText());
    assertEquals(4, prepare.path("size_bytes").asInt());
    assertFalse(ticket.toString().contains("signed-put"));
    server.enqueue(new MockResponse().setResponseCode(200));
    client.templateFiles().uploadContent(ticket, file);
    RecordedRequest put = server.takeRequest(5, TimeUnit.SECONDS);
    assertNotNull(put);
    assertEquals("PUT", put.getMethod());
    assertEquals("/signed-put", put.getPath());
    // 预签名直传不携带平台 Authorization。
    assertNull(put.getHeader("Authorization"));
    assertArrayEquals(new byte[] {1, 2, 3, 4}, put.getBody().readByteArray());
    json("{\"id\":\"file-1\",\"status\":\"checking\"}");
    assertEquals("checking", client.templateFiles().complete("file-1").status());
    take("POST", FILES + "/file-1/complete");
  }

  @Test
  void downloadReplacesTargetOnlyOnSuccess() throws Exception {
    Path target = temporary.resolve("out.bin");
    byte[] payload = "下载内容".getBytes(StandardCharsets.UTF_8);
    server.enqueue(
        new MockResponse()
            .setHeader("Content-Type", "application/octet-stream")
            .setBody(new Buffer().write(payload)));
    assertEquals(target, client.templateFiles().download("file-1", target));
    RecordedRequest request = take("GET", FILES + "/file-1/content");
    assertEquals("application/octet-stream", request.getHeader("Accept"));
    assertArrayEquals(payload, Files.readAllBytes(target));
    try (Stream<Path> leftovers = Files.list(temporary)) {
      assertFalse(leftovers.anyMatch(p -> p.getFileName().toString().endsWith(".part")));
    }
    Files.write(target, "old".getBytes(StandardCharsets.UTF_8));
    server.enqueue(
        new MockResponse()
            .setResponseCode(404)
            .setHeader("Content-Type", "application/json")
            .setBody("{\"error\":{\"code\":\"FILE_NOT_FOUND\",\"message\":\"文件不存在\"}}"));
    SandboxApiException error =
        assertThrows(
            SandboxApiException.class, () -> client.templateFiles().download("file-1", target));
    assertEquals("FILE_NOT_FOUND", error.code());
    take("GET", FILES + "/file-1/content");
    assertEquals("old", new String(Files.readAllBytes(target), StandardCharsets.UTF_8));
  }

  @Test
  void templateConfigAndInstanceDecodeTypedFields() throws Exception {
    json(
        "{\"data\":{\"images\":[{\"name\":\"deepseek-harness\",\"image_url\":\"registry/x\","
            + "\"harness_type\":\"dsh\"}],\"resource_configs\":[{\"cpu\":1,\"memory_mib\":2048}],"
            + "\"default_compute\":{\"cpu\":2,\"memory_mib\":4096}}}");
    AgentTemplateConfig config = client.agents().templateConfigInfo();
    take("GET", AGENT + "/template-config");
    assertEquals("deepseek-harness", config.images().get(0).name());
    assertEquals("dsh", config.images().get(0).harnessType());
    assertEquals(1, config.resourceConfigs().get(0).cpu());
    assertEquals(2048, config.resourceConfigs().get(0).memoryMiB());
    assertEquals(2, config.defaultCompute().cpu());
    json(
        "{\"data\":{\"instance_id\":\"ai-1\",\"state\":\"READY\","
            + "\"image_name\":\"deepseek-harness\"}}");
    AgentInstanceInfo instance = client.agents().getInstance("ai-1");
    take("GET", AGENT + "/instances/ai-1");
    assertEquals("ai-1", instance.instanceId());
    assertEquals("READY", instance.state());
    assertEquals("deepseek-harness", instance.imageName());
  }

  @Test
  void instanceAndSessionPagingPassLimitAndEncodedCursor() throws Exception {
    json(
        "{\"data\":{\"items\":[{\"instance_id\":\"ai-1\",\"state\":\"READY\"}],"
            + "\"next_cursor\":\"next page\"}}");
    AgentPage<AgentInstanceInfo> instances = client.agents().listInstances(2, "cur sor");
    take("GET", AGENT + "/instances?limit=2&cursor=cur%20sor");
    assertEquals("ai-1", instances.items().get(0).instanceId());
    assertEquals("next page", instances.nextCursor());
    json("{\"data\":{\"items\":[{\"session_id\":\"as-1\",\"instance_id\":\"ai-1\"}]}}");
    AgentPage<AgentSessionInfo> sessions = client.agents().listSessions("ai-1", 1, null);
    take("GET", AGENT + "/instances/ai-1/sessions?limit=1");
    assertEquals("as-1", sessions.items().get(0).sessionId());
    assertNull(sessions.nextCursor());
  }

  @Test
  void syncLaunchWaitsForOperationThenConnects() throws Exception {
    json("{\"data\":{\"instance_id\":\"ai-1\",\"operation_id\":\"op-1\"}}");
    json("{\"data\":{\"operation_id\":\"op-1\",\"status\":\"SUCCEEDED\"}}");
    json(
        "{\"data\":{\"instance_id\":\"ai-1\",\"state\":\"READY\","
            + "\"default_session_id\":\"as-1\"}}");
    AgentHandle agent =
        client
            .agents()
            .launch(
                LaunchRequest.image(OfficialImage.DEEPSEEK_HARNESS).build(), Duration.ofSeconds(5));
    take("POST", AGENT + "/instances");
    take("GET", AGENT + "/operations/op-1");
    take("GET", AGENT + "/instances/ai-1");
    assertEquals("ai-1", agent.id());
    assertEquals("as-1", agent.defaultSession().id());
  }

  @Test
  void connectRejectsInstanceThatIsNotReady() throws Exception {
    json("{\"data\":{\"instance_id\":\"ai-1\",\"state\":\"PENDING\"}}");
    SandboxApiException error =
        assertThrows(SandboxApiException.class, () -> client.agents().connect("ai-1"));
    assertEquals("INSTANCE_NOT_READY", error.code());
    take("GET", AGENT + "/instances/ai-1");
  }

  private void json(String body) {
    server.enqueue(new MockResponse().setHeader("Content-Type", "application/json").setBody(body));
  }

  /** Repeating response for poll-until-timeout tests; every request gets the same body. */
  private void alwaysJson(String body) {
    server.setDispatcher(
        new Dispatcher() {
          @Override
          public MockResponse dispatch(RecordedRequest request) {
            return new MockResponse().setHeader("Content-Type", "application/json").setBody(body);
          }
        });
  }

  private RecordedRequest take(String method, String path) throws InterruptedException {
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertNotNull(request);
    assertEquals(method, request.getMethod());
    if (path != null) {
      assertEquals(path, request.getPath());
    }
    assertEquals("Bearer platform-key", request.getHeader("Authorization"));
    return request;
  }

  private static JsonNode body(RecordedRequest request) throws IOException {
    return JSON.readTree(request.getBody().readUtf8());
  }
}
