// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.errors.NotFoundException;
import com.alibaba.dashscope.types.models.ModelQuota;
import com.alibaba.dashscope.types.models.PermissionList;
import com.alibaba.dashscope.types.models.QuotaList;
import java.io.IOException;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

/** Read-only model meta sub-resources: /models/limits and /models/permissions. */
@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class ModelMetaMockTest {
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

  private static MockResponse okJson(String json) {
    return new MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody(json);
  }

  @Test
  void limitsListParsesQuotasAndSendsFilters() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"quotas\":[{\"model\":\"qwen-plus\",\"workspace_id\":\"ws-1\","
                + "\"model_limit\":{\"request_limit\":600,\"request_limit_period\":60,"
                + "\"usage_limit\":1000000,\"usage_limit_field\":\"total_tokens\","
                + "\"usage_limit_period\":60},"
                + "\"workspace_limit\":{\"request_limit\":60,\"request_limit_period\":1}}],"
                + "\"page_no\":1,\"page_size\":20,\"total\":1},\"request_id\":\"q1\"}"));
    QuotaList page = client.models().limits().list("qwen", null, 1, 20);
    ModelQuota q = page.getQuotas().get(0);
    assertEquals(Integer.valueOf(600), q.getModelLimit().getRequestLimit());
    assertEquals(Integer.valueOf(60), q.getModelLimit().getRequestLimitPeriod());
    assertEquals(Integer.valueOf(60), q.getWorkspaceLimit().getRequestLimit());
    assertEquals(Integer.valueOf(1), q.getWorkspaceLimit().getRequestLimitPeriod());
    assertNull(q.getWorkspaceLimit().getUsageLimit());
    assertEquals("q1", page.getRequestId());
    assertEquals(
        "/models/limits?page_no=1&page_size=20&name=qwen",
        server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void limitsGetFiltersByModelAndRejectsBlank() throws Exception {
    server.enqueue(okJson("{\"output\":{\"quotas\":[{\"model\":\"qwen-plus\"}]}}"));
    assertEquals("qwen-plus", client.models().limits().get("qwen-plus").getModel());
    assertEquals(
        "/models/limits?model=qwen-plus&page_no=1&page_size=1",
        server.takeRequest(5, TimeUnit.SECONDS).getPath());
    assertThrows(IllegalArgumentException.class, () -> client.models().limits().get(""));
  }

  @Test
  void limitsGetMissingRaisesNotFound() throws Exception {
    server.enqueue(okJson("{\"output\":{\"quotas\":[]},\"request_id\":\"q2\"}"));
    NotFoundException e =
        assertThrows(NotFoundException.class, () -> client.models().limits().get("no-such"));
    assertEquals("Model.NotExist", e.getCode());
  }

  @Test
  void permissionsListSendsScopeAndAction() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"permissions\":[{\"model\":\"qwen-plus\",\"name\":\"Qwen-Plus\","
                + "\"permissions\":{\"inference\":true,\"fine_tune\":false,\"deploy\":false}}],"
                + "\"page_no\":1,\"page_size\":20,\"total\":1}}"));
    PermissionList page =
        client.models().permissions().list(null, null, "AUTHORIZED", "INFERENCE", 1, 20);
    assertEquals(Boolean.TRUE, page.getPermissions().get(0).getPermissions().getInference());
    assertEquals(
        "/models/permissions?page_no=1&page_size=20"
            + "&authorization_scope=AUTHORIZED&action=INFERENCE",
        server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void permissionsDefaultScopeOmitted() throws Exception {
    server.enqueue(okJson("{\"output\":{\"permissions\":[]}}"));
    client.models().permissions().list(null, null, null, null, 1, 20);
    assertEquals(
        "/models/permissions?page_no=1&page_size=20",
        server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void metaPageTotalUnknownAndPagination() throws Exception {
    server.enqueue(
        okJson("{\"output\":{\"quotas\":[{\"model\":\"a\"},{\"model\":\"b\"}],\"page_size\":2}}"));
    QuotaList page = client.models().limits().list(null, null, 1, 2);
    assertTrue(page.isTotalUnknown());
    assertTrue(page.hasNextPage());
    server.enqueue(okJson("{\"output\":{\"quotas\":[{\"model\":\"c\"}],\"page_size\":2}}"));
    assertEquals("c", page.nextPage().getQuotas().get(0).getModel());
    server.takeRequest(5, TimeUnit.SECONDS); // page 1 request
    assertEquals(
        "/models/limits?page_no=2&page_size=2", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void bareArrayMetaPageIsTerminal() throws Exception {
    // Bare-array wire shape: the whole list in one page, no continuation even when the array
    // outgrows the requested page size.
    server.enqueue(okJson("{\"output\":[{\"model\":\"a\"},{\"model\":\"b\"},{\"model\":\"c\"}]}"));
    QuotaList page = client.models().limits().list(null, null, 1, 2);
    assertEquals(3, page.getQuotas().size());
    assertFalse(page.hasNextPage());
    assertNull(page.nextPage());
    assertEquals(1, server.getRequestCount());
  }

  @Test
  void asyncLimitsAndPermissions() throws Exception {
    try (DashScopeAsyncClient async =
        DashScopeAsyncClient.builder()
            .apiKey("k")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .build()) {
      server.enqueue(okJson("{\"output\":{\"quotas\":[{\"model\":\"a\"}],\"total\":1}}"));
      assertEquals(
          "a",
          async
              .models()
              .limits()
              .list(null, null, 1, 20)
              .get(5, TimeUnit.SECONDS)
              .getQuotas()
              .get(0)
              .getModel());
      server.enqueue(okJson("{\"output\":{\"permissions\":[{\"model\":\"a\"}],\"total\":1}}"));
      assertEquals("a", async.models().permissions().get("a").get(5, TimeUnit.SECONDS).getModel());
    }
  }
}
