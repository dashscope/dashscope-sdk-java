// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.batches;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.ClientOptions;
import com.alibaba.dashscope.DashScopeAsyncClient;
import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.config.ConfigResolver;
import com.alibaba.dashscope.errors.DashScopeException;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.types.batches.Batch;
import com.alibaba.dashscope.types.batches.BatchCreateParams;
import com.alibaba.dashscope.types.common.AsyncCursorPage;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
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
class BatchesAsyncMockTest {
  private MockWebServer server;
  private DashScopeAsyncClient client;

  @BeforeEach
  void setUp() throws IOException {
    server = new MockWebServer();
    server.start();
    client =
        DashScopeAsyncClient.builder()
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
    return new MockResponse().setResponseCode(200).setBody(json);
  }

  @Test
  void createAndGetComplete() throws Exception {
    server.enqueue(okJson("{\"id\":\"batch_1\",\"status\":\"validating\"}"));
    Batch created =
        client
            .batches()
            .create(
                BatchCreateParams.builder()
                    .inputFileId("file-1")
                    .endpoint("/v1/chat/completions")
                    .build(),
                RequestOptions.NONE)
            .get(10, TimeUnit.SECONDS);
    assertEquals("batch_1", created.getId());
    server.enqueue(okJson("{\"id\":\"batch_1\",\"status\":\"completed\"}"));
    Batch fetched = client.batches().get("batch_1", RequestOptions.NONE).get(10, TimeUnit.SECONDS);
    assertTrue(fetched.isSucceeded());
  }

  @Test
  void asyncCursorPagination() throws Exception {
    server.enqueue(
        okJson(
            "{\"object\":\"list\",\"data\":[{\"id\":\"b1\"}],\"last_id\":\"b1\",\"has_more\":true}"));
    server.enqueue(
        okJson(
            "{\"object\":\"list\",\"data\":[{\"id\":\"b2\"}],\"last_id\":\"b2\",\"has_more\":false}"));
    AsyncCursorPage<Batch> page =
        client.batches().list(null, RequestOptions.NONE).get(10, TimeUnit.SECONDS);
    assertTrue(page.hasNextPage());
    AsyncCursorPage<Batch> next = page.nextPageAsync().get(10, TimeUnit.SECONDS);
    assertEquals("b2", next.getData().get(0).getId());
    assertFalse(next.hasNextPage());
    assertTrue(server.takeRequest(5, TimeUnit.SECONDS).getPath().contains("/batches?"));
    assertTrue(server.takeRequest(5, TimeUnit.SECONDS).getPath().contains("after=b1"));
  }

  @Test
  void waitAsyncConvergesWithoutBlockingCaller() throws Exception {
    HttpTransport transport =
        new HttpTransport(
            ConfigResolver.resolve(
                ClientOptions.builder()
                    .apiKey("test-key")
                    .baseUrl(server.url("/").toString())
                    .maxRetries(0)
                    .build()));
    ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
    try {
      BatchesAsyncService batches =
          new BatchesAsyncService(
              new BatchesService(transport, 10, 40),
              java.util.concurrent.ForkJoinPool.commonPool(),
              scheduler,
              10,
              40);
      server.enqueue(okJson("{\"id\":\"batch_1\",\"status\":\"in_progress\"}"));
      server.enqueue(okJson("{\"id\":\"batch_1\",\"status\":\"completed\"}"));
      Batch batch =
          batches
              .wait("batch_1", Duration.ofSeconds(10), RequestOptions.NONE)
              .get(10, TimeUnit.SECONDS);
      assertTrue(batch.isSucceeded());
      assertEquals(2, server.getRequestCount());
    } finally {
      scheduler.shutdownNow();
      transport.close();
    }
  }

  @Test
  void waitAsyncFailedTerminalFailsFuture() throws Exception {
    HttpTransport transport =
        new HttpTransport(
            ConfigResolver.resolve(
                ClientOptions.builder()
                    .apiKey("test-key")
                    .baseUrl(server.url("/").toString())
                    .maxRetries(0)
                    .build()));
    ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
    try {
      BatchesAsyncService batches =
          new BatchesAsyncService(
              new BatchesService(transport, 10, 40),
              java.util.concurrent.ForkJoinPool.commonPool(),
              scheduler,
              10,
              40);
      server.enqueue(okJson("{\"id\":\"batch_1\",\"status\":\"cancelled\"}"));
      try {
        batches
            .wait("batch_1", Duration.ofSeconds(10), RequestOptions.NONE)
            .get(10, TimeUnit.SECONDS);
        throw new AssertionError("expected ExecutionException");
      } catch (ExecutionException e) {
        assertTrue(e.getCause() instanceof DashScopeException);
        assertTrue(e.getCause().getMessage().contains("cancelled"));
      }
    } finally {
      scheduler.shutdownNow();
      transport.close();
    }
  }

  @Test
  void validateInputIsPlainMethod() throws Exception {
    java.nio.file.Path file = java.nio.file.Files.createTempFile("batch-input", ".jsonl");
    java.nio.file.Files.write(
        file,
        ("{\"custom_id\":\"a\",\"method\":\"POST\",\"url\":\"/u\",\"body\":{\"model\":\"m\"}}\n")
            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
    assertEquals(1, client.batches().validateInput(file));
    java.nio.file.Files.deleteIfExists(file);
  }

  @Test
  void waitFutureFailsWhenClientClosedMidWait() throws Exception {
    server.enqueue(okJson("{\"id\":\"batch_1\",\"status\":\"in_progress\"}"));
    CompletableFuture<Batch> future =
        client.batches().wait("batch_1", Duration.ofSeconds(60), RequestOptions.NONE);
    assertNotNull(
        server.takeRequest(5, TimeUnit.SECONDS)); // first poll served; next queued ~1s out
    client.close(); // drops the queued delayed poll; pending wait must fail, not hang
    try {
      future.get(5, TimeUnit.SECONDS);
      throw new AssertionError("expected ExecutionException");
    } catch (ExecutionException e) {
      assertTrue(e.getCause() instanceof IllegalStateException);
    }
  }

  @Test
  void waitFutureFailsWhenSchedulerShutsDownMidPoll() throws Exception {
    HttpTransport transport =
        new HttpTransport(
            ConfigResolver.resolve(
                ClientOptions.builder()
                    .apiKey("test-key")
                    .baseUrl(server.url("/").toString())
                    .maxRetries(0)
                    .build()));
    ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
    try {
      BatchesAsyncService batches =
          new BatchesAsyncService(
              new BatchesService(transport, 10, 40),
              java.util.concurrent.ForkJoinPool.commonPool(),
              scheduler,
              10,
              40);
      server.enqueue(okJson("{\"id\":\"batch_1\",\"status\":\"in_progress\"}"));
      // second poll's response lands AFTER the scheduler is shut down -> schedule() rejects
      server.enqueue(
          okJson("{\"id\":\"batch_1\",\"status\":\"in_progress\"}")
              .setBodyDelay(1500, TimeUnit.MILLISECONDS));
      CompletableFuture<Batch> future =
          batches.wait("batch_1", Duration.ofSeconds(60), RequestOptions.NONE);
      assertNotNull(server.takeRequest(5, TimeUnit.SECONDS));
      assertNotNull(server.takeRequest(5, TimeUnit.SECONDS));
      scheduler.shutdownNow();
      try {
        future.get(5, TimeUnit.SECONDS);
        throw new AssertionError("expected ExecutionException");
      } catch (ExecutionException e) {
        assertTrue(e.getCause() instanceof RejectedExecutionException);
      }
    } finally {
      transport.close();
    }
  }

  @Test
  void waitNullBatchIdFailsFutureInsteadOfThrowing() throws Exception {
    CompletableFuture<Batch> future =
        client.batches().wait((String) null, Duration.ofSeconds(1), RequestOptions.NONE);
    try {
      future.get(5, TimeUnit.SECONDS);
      throw new AssertionError("expected ExecutionException");
    } catch (ExecutionException e) {
      assertTrue(e.getCause() instanceof IllegalArgumentException);
    }
  }

  @Test
  void derivedClientCloseStopsPolling() throws Exception {
    for (int i = 0; i < 20; i++) {
      server.enqueue(okJson("{\"id\":\"batch_1\",\"status\":\"in_progress\"}"));
    }
    DashScopeAsyncClient derived = client.withOptions(ClientOptions.builder().build());
    CompletableFuture<Batch> future =
        derived.batches().wait("batch_1", Duration.ofSeconds(60), RequestOptions.NONE);
    assertNotNull(server.takeRequest(5, TimeUnit.SECONDS)); // first poll served
    derived.close(); // shared scheduler/executor/pool stay alive (owner still open)
    int countAtClose = server.getRequestCount();
    Thread.sleep(3500); // an unguarded chain would poll again at ~1s and ~3s
    assertEquals(countAtClose, server.getRequestCount(), "polling must stop after derived close");
    assertTrue(future.isCompletedExceptionally());
  }

  @Test
  void cancelStopsPolling() throws Exception {
    for (int i = 0; i < 20; i++) {
      server.enqueue(okJson("{\"id\":\"batch_1\",\"status\":\"in_progress\"}"));
    }
    CompletableFuture<Batch> future =
        client.batches().wait("batch_1", Duration.ofSeconds(60), RequestOptions.NONE);
    assertNotNull(server.takeRequest(5, TimeUnit.SECONDS));
    future.cancel(true);
    int countAtCancel = server.getRequestCount();
    Thread.sleep(3500);
    assertEquals(countAtCancel, server.getRequestCount(), "polling must stop after cancel");
  }
}
