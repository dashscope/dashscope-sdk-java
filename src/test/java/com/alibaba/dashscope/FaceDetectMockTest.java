// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.alibaba.dashscope.types.videos.FaceDetectResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

/** MockWebServer tests for the synchronous wan2.2-s2v-detect face check. */
@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class FaceDetectMockTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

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

  @Test
  void faceDetectPass() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"check_pass\":true,\"humanoid\":true},"
                + "\"usage\":{\"image_count\":1},\"request_id\":\"rf1\"}"));
    FaceDetectResult result = client.videos().faceDetect("https://ref/face.jpg");
    assertEquals(Boolean.TRUE, result.getCheckPass());
    assertEquals(Boolean.TRUE, result.getHumanoid());
    assertEquals("rf1", result.getRequestId());
    assertFalse(result.isError());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("POST", request.getMethod());
    assertEquals("/services/aigc/image2video/face-detect", request.getPath());
    assertNull(request.getHeader("X-DashScope-Async"));
    JsonNode body = bodyOf(request);
    assertEquals("wan2.2-s2v-detect", body.get("model").asText());
    assertEquals("https://ref/face.jpg", body.get("input").get("image_url").asText());
    assertEquals(1, server.getRequestCount());
  }

  @Test
  void faceDetectNotPass() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"check_pass\":false,\"code\":\"\",\"message\":\"\"},"
                + "\"usage\":{\"image_count\":1},\"request_id\":\"rf2\"}"));
    FaceDetectResult result = client.videos().faceDetect("https://ref/cat.jpg");
    assertEquals(Boolean.FALSE, result.getCheckPass());
    assertNull(result.getHumanoid());
    assertEquals("rf2", result.getRequestId());
    assertEquals(1, server.getRequestCount());
  }

  @Test
  void faceDetectRejectsBlankImageUrl() {
    assertThrows(IllegalArgumentException.class, () -> client.videos().faceDetect(null));
    assertThrows(IllegalArgumentException.class, () -> client.videos().faceDetect(""));
    assertEquals(0, server.getRequestCount());
  }

  @Test
  void asyncFaceDetect() throws Exception {
    try (DashScopeAsyncClient async =
        DashScopeAsyncClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .build()) {
      server.enqueue(
          okJson(
              "{\"output\":{\"check_pass\":true,\"humanoid\":true},"
                  + "\"usage\":{\"image_count\":1},\"request_id\":\"rf3\"}"));
      FaceDetectResult result =
          async.videos().faceDetect("https://ref/face.jpg").get(10, TimeUnit.SECONDS);
      assertEquals(Boolean.TRUE, result.getCheckPass());
      assertEquals(
          "/services/aigc/image2video/face-detect",
          server.takeRequest(5, TimeUnit.SECONDS).getPath());
    }
  }
}
