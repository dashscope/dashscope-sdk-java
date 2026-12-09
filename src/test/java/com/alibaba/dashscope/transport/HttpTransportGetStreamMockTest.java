// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.transport;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.ClientOptions;
import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.config.ConfigResolver;
import com.alibaba.dashscope.errors.ApiStatusException;
import com.alibaba.dashscope.errors.NotFoundException;
import com.alibaba.dashscope.transport.sse.SseStream;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

/**
 * {@link HttpTransport#executeGetStream} (GET + plain {@code data:}-frame SSE, the agentstudio
 * session-stream shape) and {@link HttpTransport#executeGetBytes} (raw body download).
 */
@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@ClearEnvironmentVariable(key = "DASHSCOPE_API_KEY")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class HttpTransportGetStreamMockTest {
  private MockWebServer server;
  private HttpTransport transport;

  @BeforeEach
  void setUp() throws Exception {
    server = new MockWebServer();
    server.start();
    transport =
        new HttpTransport(
            ConfigResolver.resolve(
                ClientOptions.builder()
                    .apiKey("test-key")
                    .baseUrl(server.url("/api/v1/agentstudio").toString())
                    .build()));
  }

  @AfterEach
  void tearDown() throws Exception {
    transport.close();
    server.close();
  }

  @Test
  void getStreamYieldsDataFramesAndCarriesAuthHeaders() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .addHeader("Content-Type", "text/event-stream")
            .setBody(
                "data: {\"type\":\"message\",\"role\":\"assistant\"}\n\n"
                    + "data: {\"type\":\"session_status\"}\n\n"
                    + "data: [DONE]\n\n"));
    RequestOptions options =
        RequestOptions.builder().timeout(Duration.ofSeconds(5)).apiKey("test-key").build();
    SseStream stream =
        transport.executeGetStream(
            "/sessions/s1/events/stream", query("page", "tok_2"), "agentstudio", options);
    int frames = 0;
    for (JsonNode frame : stream) {
      frames++;
      assertTrue(frame.isObject());
    }
    assertEquals(2, frames);
    stream.close();
    RecordedRequest req = server.takeRequest();
    assertEquals("GET", req.getMethod());
    assertEquals(
        "/api/v1/agentstudio/sessions/s1/events/stream", req.getRequestUrl().encodedPath());
    assertEquals("tok_2", req.getRequestUrl().queryParameter("page"));
    assertEquals("Bearer test-key", req.getHeader("Authorization"));
    assertEquals("text/event-stream", req.getHeader("Accept"));
    assertTrue(
        req.getHeader("x-dashscope-sdk-client")
            .equals("java-sdk/" + com.alibaba.dashscope.shared.SdkInfo.VERSION + "/agentstudio3"));
  }

  @Test
  void getStreamPreservesPreEncodedRepeatedQueryKeys() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .addHeader("Content-Type", "text/event-stream")
            .setBody("data: [DONE]\n\n"));
    SseStream stream =
        transport.executeGetStream(
            "/sessions/s1/events/stream?event_deltas[]=message&event_deltas[]=reasoning",
            null,
            "agentstudio",
            RequestOptions.NONE);
    // Drain the stream so the request is recorded.
    for (JsonNode ignored : stream) {}
    stream.close();
    RecordedRequest req = server.takeRequest();
    assertEquals(2, req.getRequestUrl().queryParameterValues("event_deltas[]").size());
    assertEquals("message", req.getRequestUrl().queryParameter("event_deltas[]"));
  }

  @Test
  void getStreamOpenFailureRaisesWithoutRetry() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(500).setBody("boom"));
    HttpTransport retrying =
        new HttpTransport(
            ConfigResolver.resolve(
                ClientOptions.builder()
                    .apiKey("test-key")
                    .baseUrl(server.url("/api/v1/agentstudio").toString())
                    .maxRetries(3)
                    .build()));
    try {
      ApiStatusException ex =
          assertThrows(
              ApiStatusException.class,
              () ->
                  retrying.executeGetStream(
                      "/sessions/s1/events/stream", null, "agentstudio", RequestOptions.NONE));
      assertEquals(500, ex.getStatusCode());
      // NoRetry tag: SSE open failures must not be retried even with maxRetries(3).
      assertEquals(1, server.getRequestCount());
    } finally {
      retrying.close();
    }
  }

  @Test
  void getStreamNotFoundErrorMapsThroughCatalog() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(404)
            .addHeader("Content-Type", "application/json")
            .setBody(
                "{\"code\":\"AgentNotFound\",\"message\":\"agent not found\","
                    + "\"request_id\":\"req-404\"}"));
    NotFoundException ex =
        assertThrows(
            NotFoundException.class,
            () ->
                transport.executeGetStream(
                    "/sessions/nope/events/stream", null, "agentstudio", RequestOptions.NONE));
    assertEquals(404, ex.getStatusCode());
    assertEquals("AgentNotFound", ex.getCode());
    assertEquals("req-404", ex.getRequestId());
    assertEquals(1, server.getRequestCount());
  }

  @Test
  void getBytesReturnsRawBody() throws Exception {
    byte[] content = new byte[] {0, 1, 2, (byte) 0xFF, (byte) 0xFE};
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .addHeader("Content-Type", "application/octet-stream")
            .setBody(""));
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .addHeader("Content-Type", "application/octet-stream")
            .setBody(new okio.Buffer().write(content)));
    // First response intentionally empty: also asserts an empty body yields zero bytes.
    byte[] empty =
        transport.executeGetBytes("/files/f_empty/content", "agentstudio", RequestOptions.NONE);
    assertEquals(0, empty.length);
    byte[] bytes =
        transport.executeGetBytes("/files/f1/content", "agentstudio", RequestOptions.NONE);
    assertArrayEquals(content, bytes);
    RecordedRequest req = server.takeRequest();
    server.takeRequest();
    assertEquals("GET", req.getMethod());
    assertEquals("/api/v1/agentstudio/files/f_empty/content", req.getRequestUrl().encodedPath());
    assertEquals("Bearer test-key", req.getHeader("Authorization"));
  }

  @Test
  void getBytesOpenFailureRaises() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(403)
            .addHeader("Content-Type", "application/json")
            .setBody("{\"error\":{\"code\":\"AccessDenied\",\"message\":\"denied\"}}"));
    ApiStatusException ex =
        assertThrows(
            ApiStatusException.class,
            () ->
                transport.executeGetBytes("/files/f1/content", "agentstudio", RequestOptions.NONE));
    assertEquals(403, ex.getStatusCode());
    assertEquals("AccessDenied", ex.getCode());
    assertEquals(1, server.getRequestCount());
  }

  @Test
  void getStreamTerminatesAtEofWithoutDoneFrame() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .addHeader("Content-Type", "text/event-stream")
            .setBody("data: {\"type\":\"message\"}\n\n")); // EOF, no [DONE]
    SseStream stream =
        transport.executeGetStream(
            "/sessions/s1/events/stream", null, "agentstudio", RequestOptions.NONE);
    java.util.Iterator<JsonNode> it = stream.iterator();
    assertTrue(it.hasNext());
    assertEquals("message", it.next().get("type").asText());
    assertFalse(it.hasNext());
    stream.close();
  }

  private static Map<String, String> query(String key, String value) {
    Map<String, String> map = new LinkedHashMap<>();
    map.put(key, value);
    return map;
  }
}
