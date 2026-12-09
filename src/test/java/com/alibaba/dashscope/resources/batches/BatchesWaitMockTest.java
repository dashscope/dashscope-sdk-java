// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.batches;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.ClientOptions;
import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.config.ConfigResolver;
import com.alibaba.dashscope.errors.ApiStatusException;
import com.alibaba.dashscope.errors.ApiTimeoutException;
import com.alibaba.dashscope.errors.DashScopeException;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.types.batches.Batch;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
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
class BatchesWaitMockTest {
  private MockWebServer server;
  private HttpTransport transport;
  private BatchesService batches;

  @BeforeEach
  void setUp() throws IOException {
    server = new MockWebServer();
    server.start();
    transport = transport(true);
    batches = new BatchesService(transport, 10, 40);
  }

  @AfterEach
  void tearDown() throws IOException {
    transport.close();
    server.shutdown();
  }

  private HttpTransport transport(boolean raiseOnError) {
    return new HttpTransport(
        ConfigResolver.resolve(
            ClientOptions.builder()
                .apiKey("test-key")
                .baseUrl(server.url("/").toString())
                .maxRetries(0)
                .raiseOnError(raiseOnError)
                .build()));
  }

  private static MockResponse batchJson(String status, String extra) {
    return new MockResponse()
        .setResponseCode(200)
        .setBody("{\"id\":\"batch_1\",\"status\":\"" + status + "\"" + extra + "}");
  }

  @Test
  void waitConvergesToCompleted() throws Exception {
    server.enqueue(batchJson("validating", ""));
    server.enqueue(batchJson("in_progress", ""));
    server.enqueue(batchJson("completed", ",\"output_file_id\":\"file-out\""));
    Batch batch = batches.wait("batch_1", Duration.ofSeconds(10), RequestOptions.NONE);
    assertTrue(batch.isSucceeded());
    assertEquals(3, server.getRequestCount());
  }

  @Test
  void failedRaisesWithErrorsDetail() {
    server.enqueue(
        batchJson(
            "failed", ",\"errors\":{\"object\":\"list\",\"data\":[{\"message\":\"line 3 bad\"}]}"));
    ApiStatusException e =
        assertThrows(
            ApiStatusException.class,
            () -> batches.wait("batch_1", Duration.ofSeconds(10), RequestOptions.NONE));
    assertTrue(e.getMessage().contains("line 3 bad"));
  }

  @Test
  void failedWithoutDetailUsesFallbackMessage() {
    server.enqueue(batchJson("failed", ""));
    ApiStatusException e =
        assertThrows(
            ApiStatusException.class,
            () -> batches.wait("batch_1", Duration.ofSeconds(10), RequestOptions.NONE));
    assertTrue(e.getMessage().contains("batch batch_1 failed"));
  }

  @Test
  void cancelledAndExpiredRaiseDashScopeException() {
    server.enqueue(batchJson("cancelled", ""));
    DashScopeException cancelled =
        assertThrows(
            DashScopeException.class,
            () -> batches.wait("batch_1", Duration.ofSeconds(10), RequestOptions.NONE));
    assertEquals("batch batch_1 was cancelled while waiting", cancelled.getMessage());
    server.enqueue(batchJson("expired", ""));
    DashScopeException expired =
        assertThrows(
            DashScopeException.class,
            () -> batches.wait("batch_1", Duration.ofSeconds(10), RequestOptions.NONE));
    assertEquals("batch batch_1 was expired while waiting", expired.getMessage());
  }

  @Test
  void budgetExhaustionThrowsTimeoutWithBatchId() {
    server.enqueue(batchJson("in_progress", "").setBodyDelay(200, TimeUnit.MILLISECONDS));
    ApiTimeoutException e =
        assertThrows(
            ApiTimeoutException.class,
            () -> batches.wait("batch_1", Duration.ofMillis(50), RequestOptions.NONE));
    assertTrue(e.getMessage().contains("batch_1"));
  }

  @Test
  void notRaisingReturnsErrorEnvelopeFromPoll() throws Exception {
    try (HttpTransport lax = transport(false)) {
      BatchesService laxBatches = new BatchesService(lax, 10, 40);
      server.enqueue(
          new MockResponse()
              .setResponseCode(404)
              .setBody("{\"error\":{\"code\":\"NotFound\",\"message\":\"gone\"}}"));
      Batch batch = laxBatches.wait("batch_1", Duration.ofSeconds(10), RequestOptions.NONE);
      assertTrue(batch.isError());
      assertEquals("NotFound", batch.getCode());
      assertEquals(404, batch.getStatusCode());
    }
  }

  @Test
  void notRaisingReturnsFailedTerminalWithoutThrowing() throws Exception {
    try (HttpTransport lax = transport(false)) {
      BatchesService laxBatches = new BatchesService(lax, 10, 40);
      server.enqueue(batchJson("failed", ""));
      Batch batch = laxBatches.wait("batch_1", Duration.ofSeconds(10), RequestOptions.NONE);
      assertEquals("failed", batch.getStatus());
    }
  }

  @Test
  void waitAcceptsBatchObject() throws Exception {
    server.enqueue(batchJson("completed", ""));
    Batch seed =
        com.alibaba.dashscope.transport.JsonSupport.mapper()
            .convertValue(
                com.alibaba.dashscope.transport.JsonSupport.readTree(
                    "{\"id\":\"batch_1\",\"status\":\"in_progress\"}"),
                Batch.class);
    Batch batch = batches.wait(seed, Duration.ofSeconds(10), RequestOptions.NONE);
    assertTrue(batch.isSucceeded());
  }

  @Test
  void singleArgOverloadsUseDefaults() throws Exception {
    server.enqueue(batchJson("completed", ""));
    assertTrue(batches.wait("batch_1").isSucceeded());
    server.enqueue(batchJson("completed", ""));
    assertTrue(batches.wait("batch_1", Duration.ofSeconds(10)).isSucceeded());
    server.enqueue(batchJson("completed", ""));
    Batch seed =
        com.alibaba.dashscope.transport.JsonSupport.mapper()
            .convertValue(
                com.alibaba.dashscope.transport.JsonSupport.readTree(
                    "{\"id\":\"batch_1\",\"status\":\"in_progress\"}"),
                Batch.class);
    assertTrue(batches.wait(seed).isSucceeded());
    server.enqueue(batchJson("completed", ""));
    assertTrue(batches.wait(seed, Duration.ofSeconds(10)).isSucceeded());
  }
}
