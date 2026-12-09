// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.applications.agentstudio.AgentStudioClient;
import com.alibaba.dashscope.applications.agentstudio.exception.InputRequiredException;
import com.alibaba.dashscope.applications.agentstudio.param.UsageQueryParam;
import com.alibaba.dashscope.applications.agentstudio.resource.AgentStudioJson;
import com.alibaba.dashscope.applications.agentstudio.resource.Usage;
import com.alibaba.dashscope.errors.ApiStatusException;
import com.alibaba.dashscope.errors.SdkException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

/** Wire-contract tests for the usage summary / trend endpoints (flat data envelope). */
@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@ClearEnvironmentVariable(key = "DASHSCOPE_API_REGION")
@ClearEnvironmentVariable(key = "DASHSCOPE_AGENTSTUDIO_URL")
@ClearEnvironmentVariable(key = "AGENTSTUDIO_URL")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
@Execution(ExecutionMode.SAME_THREAD)
class AgentStudioUsageMockTest {
  @Test
  public void sessionSummaryPreservesNullAndUnits() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      server.start();
      server.enqueue(
          json(
              "{\"request_id\":\"req-summary\",\"data\":{\"usage\":{\"total\":{\"total_tokens\":"
                  + "{\"value\":null,\"unit\":\"tokens\"}},\"models\":[],\"tools\":[]}}}}"));
      try (AgentStudioClient client = client(server)) {
        Usage.Result result =
            client
                .usage()
                .summary(
                    UsageQueryParam.builder().dimension("session").sessionId("sesn-test").build());
        assertEquals("req-summary", result.getRequestId());
        assertTrue(
            result
                .getData()
                .getAsJsonObject("usage")
                .getAsJsonObject("total")
                .getAsJsonObject("total_tokens")
                .get("value")
                .isJsonNull());
        RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
        assertEquals("POST", request.getMethod());
        assertEquals("/agentstudio/usage/summary", request.getPath());
        assertEquals("Bearer test-key", request.getHeader("Authorization"));
        JsonNode body = AgentStudioJson.mapper().readTree(request.getBody().readUtf8());
        assertEquals(2, body.size());
        assertEquals("sesn-test", body.get("session_id").asText());
      }
    }
  }

  @Test
  public void asyncTrendKeepsBodyAndCursor() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      server.start();
      server.enqueue(
          json(
              "{\"request_id\":\"req-trend\",\"data\":{\"points\":[],\"has_more\":true,"
                  + "\"next_page_token\":\"opaque+/=\"}}"));
      server.enqueue(
          json(
              "{\"request_id\":\"req-last\",\"data\":{\"points\":[],\"has_more\":false,"
                  + "\"next_page_token\":null}}"));
      try (AgentStudioClient client = client(server)) {
        UsageQueryParam param =
            UsageQueryParam.builder()
                .dimension("agent")
                .agentId("agent-test")
                .agentVersion("1")
                .granularity("hour")
                .pageSize(1)
                .timeRange(
                    UsageQueryParam.TimeRange.builder()
                        .startTime("2026-11-02T10:15:30+08:00")
                        .endTime("2026-11-02T14:00:01+08:00")
                        .build())
                .build();
        Usage.Result first = client.usage().trendAsync(param).get(5, TimeUnit.SECONDS);
        param.setPageToken(first.getData().get("next_page_token").getAsString());
        Usage.Result last = client.usage().trend(param);
        assertFalse(last.getData().get("has_more").getAsBoolean());
        assertTrue(last.getData().get("next_page_token").isJsonNull());
        RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
        assertEquals("/agentstudio/usage/trend", request.getPath());
        JsonNode body = AgentStudioJson.mapper().readTree(request.getBody().readUtf8());
        assertFalse(body.has("page_token"));
        assertEquals(
            "2026-11-02T10:15:30+08:00", body.get("time_range").get("start_time").asText());
        RecordedRequest secondRequest = server.takeRequest(5, TimeUnit.SECONDS);
        JsonNode next = AgentStudioJson.mapper().readTree(secondRequest.getBody().readUtf8());
        assertEquals("opaque+/=", next.get("page_token").asText());
        assertEquals(body, remove(next, "page_token"));
      }
    }
  }

  @Test
  public void summaryAsyncAndServiceErrors() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      server.start();
      server.enqueue(
          json(
              "{\"request_id\":\"req-large\",\"data\":{\"value\":9007199254740993,"
                  + "\"ratio\":0.4}}"));
      server.enqueue(
          json("{\"type\":\"error\",\"error\":{\"code\":\"page_token_expired\","
                  + "\"message\":\"expired\"},\"request_id\":\"req-error\"}")
              .setResponseCode(410));
      try (AgentStudioClient client = client(server)) {
        UsageQueryParam param = UsageQueryParam.builder().dimension("workspace").build();
        Usage.Result result = client.usage().summaryAsync(param).get(5, TimeUnit.SECONDS);
        assertEquals(9007199254740993L, result.getData().get("value").getAsLong());
        assertEquals(0.4, result.getData().get("ratio").getAsDouble());
        assertThrows(ApiStatusException.class, () -> client.usage().trend(param));
        // A null param surfaces as an InputRequiredException-wrapping SdkException.
        SdkException missing = assertThrows(SdkException.class, () -> client.usage().summary(null));
        assertTrue(missing.getCause() instanceof InputRequiredException);
      }
    }
  }

  /** Jackson equivalent of Gson's {@code JsonObject.remove(key)} for the cursor comparison. */
  private static JsonNode remove(JsonNode node, String key) {
    ObjectNode copy = ((ObjectNode) node).deepCopy();
    copy.remove(key);
    return copy;
  }

  private AgentStudioClient client(MockWebServer server) {
    return AgentStudioClient.builder()
        .baseUrl(server.url("/agentstudio").toString())
        .apiKey("test-key")
        .build();
  }

  private MockResponse json(String body) {
    return new MockResponse().setHeader("Content-Type", "application/json").setBody(body);
  }
}
