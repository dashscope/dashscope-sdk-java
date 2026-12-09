// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.applications.agentstudio.resource.Security;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

/** Security overview/agent-logs wire mapping (snake_case fields of the nested models). */
@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@ClearEnvironmentVariable(key = "DASHSCOPE_API_REGION")
@ClearEnvironmentVariable(key = "DASHSCOPE_AGENTSTUDIO_URL")
@ClearEnvironmentVariable(key = "AGENTSTUDIO_URL")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
@Execution(ExecutionMode.SAME_THREAD)
class AgentStudioSecurityMockTest {
  private MockWebServer server;
  private Security security;

  @BeforeEach
  void setUp() throws Exception {
    server = new MockWebServer();
    server.start();
    security = new Security(server.url("/api/v1/agentstudio").toString(), null, "test-key");
  }

  @AfterEach
  void tearDown() throws Exception {
    server.shutdown();
  }

  @Test
  void overviewMapsNestedSnakeCaseFields() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/json")
            .setBody(
                "{\"capabilities\":[{\"key\":\"green_net\",\"enabled\":true}],"
                    + "\"content_safety\":{\"hit\":2,\"scanned\":10},"
                    + "\"file_scan\":{\"hit\":0,\"scanned\":5},"
                    + "\"skill_scan\":{\"hit\":1,\"scanned\":3},"
                    + "\"request_id\":\"req-sec\"}"));
    Security.SecurityOverview overview = security.overview();
    assertEquals("green_net", overview.getCapabilities().get(0).getKey());
    assertEquals(Boolean.TRUE, overview.getCapabilities().get(0).getEnabled());
    assertEquals(Long.valueOf(2), overview.getContentSafety().getHit());
    assertEquals(Long.valueOf(10), overview.getContentSafety().getScanned());
    assertEquals(Long.valueOf(0), overview.getFileScan().getHit());
    assertEquals(Long.valueOf(1), overview.getSkillScan().getHit());
    assertEquals("req-sec", overview.getRequestId());
    RecordedRequest req = server.takeRequest();
    assertEquals("GET", req.getMethod());
    assertTrue(req.getPath().endsWith("/api/v1/agentstudio/security/overview"));
  }

  @Test
  void agentLogsMapsAlertFields() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/json")
            .setBody(
                "{\"stats\":{\"total\":1,\"high\":1,\"medium\":0,\"low\":0},"
                    + "\"data\":[{\"alert_id\":\"al_1\",\"level\":\"high\",\"type\":\"content_safety\"}],"
                    + "\"next_page\":null}"));
    Security.SecurityAlertList alerts =
        security.listAgentLogs(null); // param == null uses the default empty query
    assertEquals(Long.valueOf(1), alerts.getStats().getTotal());
    assertEquals("al_1", alerts.getData().get(0).getAlertId());
    RecordedRequest req = server.takeRequest();
    assertTrue(req.getPath().endsWith("/api/v1/agentstudio/security/agent_logs"));
  }
}
