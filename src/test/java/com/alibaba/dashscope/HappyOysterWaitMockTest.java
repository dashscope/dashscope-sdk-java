// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.errors.ApiTimeoutException;
import com.alibaba.dashscope.errors.DashScopeException;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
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
class HappyOysterWaitMockTest {
  private static final String GENERATING =
      "{\"code\":0,\"message\":null,\"data\":{\"encryptedWorldId\":\"enc_1\","
          + "\"status\":\"generating\",\"firstFrame\":null}}";
  private static final String READY =
      "{\"code\":0,\"message\":null,\"data\":{\"encryptedWorldId\":\"enc_1\","
          + "\"status\":\"ready\",\"firstFrame\":\"https://cdn/f.jpg\",\"name\":\"W\",\"mode\":1}}";
  private static final String FAILED =
      "{\"code\":0,\"message\":null,\"data\":{\"encryptedWorldId\":\"enc_1\","
          + "\"status\":\"failed\",\"firstFrame\":null}}";
  private static final Duration GAP = Duration.ofMillis(20);
  private static final Duration BUDGET = Duration.ofSeconds(5);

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

  private void enqueue(String body, int times) {
    for (int i = 0; i < times; i++) {
      server.enqueue(new MockResponse().setResponseCode(200).setBody(body));
    }
  }

  @Test
  void syncWaitReturnsOnReady() throws Exception {
    enqueue(GENERATING, 1);
    enqueue(READY, 1);
    assertEquals(
        "ready",
        client.happyoyster().adventure().waitForWorldReady("enc_1", GAP, BUDGET).getStatus());
    assertEquals(2, server.getRequestCount());
  }

  @Test
  void syncWaitThrowsOnFailed() {
    enqueue(FAILED, 1);
    DashScopeException e =
        assertThrows(
            DashScopeException.class,
            () -> client.happyoyster().adventure().waitForWorldReady("enc_1", GAP, BUDGET));
    assertTrue(e.getMessage().contains("build failed"));
  }

  @Test
  void syncWaitTimesOut() {
    enqueue(GENERATING, 200);
    assertThrows(
        ApiTimeoutException.class,
        () ->
            client
                .happyoyster()
                .adventure()
                .waitForWorldReady("enc_1", GAP, Duration.ofMillis(120)));
  }

  @Test
  void asyncWaitTimesOutWithQueuedPoll() {
    try (DashScopeAsyncClient derived =
        asyncClient.withOptions(ClientOptions.builder().executor(task -> {}).build())) {
      CompletableFuture<?> wait =
          derived.happyoyster().adventure().waitForWorldReady("enc_1", GAP, Duration.ofMillis(50));
      ExecutionException error =
          assertThrows(ExecutionException.class, () -> wait.get(1, TimeUnit.SECONDS));
      assertTrue(error.getCause() instanceof ApiTimeoutException);
      assertEquals(0, server.getRequestCount());
    }
  }

  @Test
  void asyncWaitCompletesOnReady() throws Exception {
    enqueue(GENERATING, 1);
    enqueue(READY, 1);
    assertEquals(
        "ready",
        asyncClient
            .happyoyster()
            .adventure()
            .waitForWorldReady("enc_1", GAP, BUDGET)
            .get(5, TimeUnit.SECONDS)
            .getStatus());
  }

  @Test
  void asyncWaitCloseStopsPolling() throws Exception {
    enqueue(GENERATING, 200);
    CompletableFuture<com.alibaba.dashscope.types.happyoyster.WorldBuildStatus> future =
        asyncClient.happyoyster().adventure().waitForWorldReady("enc_1", GAP, BUDGET);
    Thread.sleep(60); // let at least one poll land
    asyncClient.close();
    ExecutionException e =
        assertThrows(ExecutionException.class, () -> future.get(5, TimeUnit.SECONDS));
    assertTrue(e.getCause() instanceof IllegalStateException);
    Thread.sleep(150); // settle: an already-dispatched poll may still land; no new ones after
    int count = server.getRequestCount();
    Thread.sleep(150);
    assertEquals(count, server.getRequestCount());
  }

  @Test
  void asyncWaitCancelStopsPolling() throws Exception {
    enqueue(GENERATING, 200);
    CompletableFuture<com.alibaba.dashscope.types.happyoyster.WorldBuildStatus> future =
        asyncClient.happyoyster().adventure().waitForWorldReady("enc_1", GAP, BUDGET);
    Thread.sleep(60);
    future.cancel(true);
    Thread.sleep(150); // settle: an already-dispatched poll may still land; isDone stops the chain
    int count = server.getRequestCount();
    Thread.sleep(150);
    assertEquals(count, server.getRequestCount());
  }
}
