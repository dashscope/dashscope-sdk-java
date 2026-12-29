// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.batches;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.ClientOptions;
import com.alibaba.dashscope.DashScopeAsyncClient;
import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.config.ConfigResolver;
import com.alibaba.dashscope.errors.ApiStatusException;
import com.alibaba.dashscope.errors.ApiTimeoutException;
import com.alibaba.dashscope.errors.DashScopeException;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.types.batches.Batch;
import com.alibaba.dashscope.types.batches.BatchCreateParams;
import com.alibaba.dashscope.types.common.AsyncCursorPage;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Queue;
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
class BatchesWaitMockTest {
  private MockWebServer server;
  private HttpTransport transport;
  private BatchesService batches;
  private DashScopeAsyncClient asyncClient;

  @BeforeEach
  void setUp() throws IOException {
    server = new MockWebServer();
    server.start();
    transport = transport(true);
    batches = new BatchesService(transport, 10, 40);
    asyncClient =
        DashScopeAsyncClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .build();
  }

  @AfterEach
  void tearDown() throws IOException {
    asyncClient.close();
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

  private static MockResponse okJson(String json) {
    return new MockResponse().setResponseCode(200).setBody(json);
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

  @Test
  void createAndGetComplete() throws Exception {
    server.enqueue(okJson("{\"id\":\"batch_1\",\"status\":\"validating\"}"));
    Batch created =
        asyncClient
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
    Batch fetched =
        asyncClient.batches().get("batch_1", RequestOptions.NONE).get(10, TimeUnit.SECONDS);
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
        asyncClient.batches().list(null, RequestOptions.NONE).get(10, TimeUnit.SECONDS);
    assertTrue(page.hasNextPage());
    AsyncCursorPage<Batch> next = page.nextPageAsync().get(10, TimeUnit.SECONDS);
    assertEquals("b2", next.getData().get(0).getId());
    assertFalse(next.hasNextPage());
    // No list params → no query string at all (unset limit is left to the server default).
    assertEquals("/batches", server.takeRequest(5, TimeUnit.SECONDS).getPath());
    assertTrue(server.takeRequest(5, TimeUnit.SECONDS).getPath().contains("after=b1"));
  }

  @Test
  void waitAsyncConvergesWithoutBlockingCaller() throws Exception {
    HttpTransport asyncTransport =
        new HttpTransport(
            ConfigResolver.resolve(
                ClientOptions.builder()
                    .apiKey("test-key")
                    .baseUrl(server.url("/").toString())
                    .maxRetries(0)
                    .build()));
    ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
    try {
      BatchesAsyncService asyncBatches =
          new BatchesAsyncService(
              new BatchesService(asyncTransport, 10, 40),
              java.util.concurrent.ForkJoinPool.commonPool(),
              scheduler,
              10,
              40);
      server.enqueue(okJson("{\"id\":\"batch_1\",\"status\":\"in_progress\"}"));
      server.enqueue(okJson("{\"id\":\"batch_1\",\"status\":\"completed\"}"));
      Batch batch =
          asyncBatches
              .wait("batch_1", Duration.ofSeconds(10), RequestOptions.NONE)
              .get(10, TimeUnit.SECONDS);
      assertTrue(batch.isSucceeded());
      assertEquals(2, server.getRequestCount());
    } finally {
      scheduler.shutdownNow();
      asyncTransport.close();
    }
  }

  @Test
  void waitAsyncFailedTerminalFailsFuture() throws Exception {
    HttpTransport asyncTransport =
        new HttpTransport(
            ConfigResolver.resolve(
                ClientOptions.builder()
                    .apiKey("test-key")
                    .baseUrl(server.url("/").toString())
                    .maxRetries(0)
                    .build()));
    ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
    try {
      BatchesAsyncService asyncBatches =
          new BatchesAsyncService(
              new BatchesService(asyncTransport, 10, 40),
              java.util.concurrent.ForkJoinPool.commonPool(),
              scheduler,
              10,
              40);
      server.enqueue(okJson("{\"id\":\"batch_1\",\"status\":\"cancelled\"}"));
      try {
        asyncBatches
            .wait("batch_1", Duration.ofSeconds(10), RequestOptions.NONE)
            .get(10, TimeUnit.SECONDS);
        throw new AssertionError("expected ExecutionException");
      } catch (ExecutionException e) {
        assertTrue(e.getCause() instanceof DashScopeException);
        assertTrue(e.getCause().getMessage().contains("cancelled"));
      }
    } finally {
      scheduler.shutdownNow();
      asyncTransport.close();
    }
  }

  @Test
  void validateInputIsPlainMethod() throws Exception {
    java.nio.file.Path file = java.nio.file.Files.createTempFile("batch-input", ".jsonl");
    java.nio.file.Files.write(
        file,
        ("{\"custom_id\":\"a\",\"method\":\"POST\",\"url\":\"/u\",\"body\":{\"model\":\"m\"}}\n")
            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
    assertEquals(1, asyncClient.batches().validateInput(file));
    java.nio.file.Files.deleteIfExists(file);
  }

  @Test
  void waitFutureFailsWhenClientClosedMidWait() throws Exception {
    server.enqueue(okJson("{\"id\":\"batch_1\",\"status\":\"in_progress\"}"));
    CompletableFuture<Batch> future =
        asyncClient.batches().wait("batch_1", Duration.ofSeconds(60), RequestOptions.NONE);
    assertNotNull(
        server.takeRequest(5, TimeUnit.SECONDS)); // first poll served; next queued ~1s out
    asyncClient.close(); // drops the queued delayed poll; pending wait must fail, not hang
    try {
      future.get(5, TimeUnit.SECONDS);
      throw new AssertionError("expected ExecutionException");
    } catch (ExecutionException e) {
      assertTrue(e.getCause() instanceof IllegalStateException);
    }
  }

  @Test
  void waitFutureFailsWhenSchedulerShutsDownMidPoll() throws Exception {
    HttpTransport asyncTransport =
        new HttpTransport(
            ConfigResolver.resolve(
                ClientOptions.builder()
                    .apiKey("test-key")
                    .baseUrl(server.url("/").toString())
                    .maxRetries(0)
                    .build()));
    ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
    try {
      BatchesAsyncService asyncBatches =
          new BatchesAsyncService(
              new BatchesService(asyncTransport, 10, 40),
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
          asyncBatches.wait("batch_1", Duration.ofSeconds(60), RequestOptions.NONE);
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
      asyncTransport.close();
    }
  }

  @Test
  void waitNullBatchIdFailsFutureInsteadOfThrowing() throws Exception {
    CompletableFuture<Batch> future =
        asyncClient.batches().wait((String) null, Duration.ofSeconds(1), RequestOptions.NONE);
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
    DashScopeAsyncClient derived = asyncClient.withOptions(ClientOptions.builder().build());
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
  void parentCloseFailsDerivedClientPendingWait() throws Exception {
    for (int i = 0; i < 20; i++) {
      server.enqueue(okJson("{\"id\":\"batch_1\",\"status\":\"in_progress\"}"));
    }
    DashScopeAsyncClient derived = asyncClient.withOptions(ClientOptions.builder().build());
    CompletableFuture<Batch> future =
        derived.batches().wait("batch_1", Duration.ofSeconds(60), RequestOptions.NONE);
    assertNotNull(
        server.takeRequest(5, TimeUnit.SECONDS)); // first poll served; next queued ~1s out
    asyncClient.close(); // parent owns the shared scheduler; the derived wait must fail, not hang
    try {
      future.get(5, TimeUnit.SECONDS);
      throw new AssertionError("expected ExecutionException");
    } catch (ExecutionException e) {
      assertTrue(e.getCause() instanceof IllegalStateException);
    }
  }

  @Test
  void cancelBeforeQueuedPollStartsPreventsGet() {
    server.enqueue(batchJson("completed", ""));
    Queue<Runnable> tasks = new ArrayDeque<>();
    ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
    try {
      BatchesAsyncService queued = new BatchesAsyncService(batches, tasks::add, scheduler);
      CompletableFuture<Batch> wait = queued.wait("batch_1", Duration.ofSeconds(5));
      Runnable poll = tasks.remove();
      assertTrue(wait.cancel(true));
      poll.run();
      assertEquals(0, server.getRequestCount());
      assertTrue(wait.isCancelled());
    } finally {
      scheduler.shutdownNow();
    }
  }

  @Test
  void parentCloseRejectsNewWaitOnDerivedClientWithoutUsingPollExecutor() {
    Queue<Runnable> tasks = new ArrayDeque<>();
    try (DashScopeAsyncClient derived =
        asyncClient.withOptions(ClientOptions.builder().executor(tasks::add).build())) {
      asyncClient.close();
      CompletableFuture<Batch> wait = derived.batches().wait("batch_1", Duration.ofSeconds(60));
      ExecutionException error =
          assertThrows(ExecutionException.class, () -> wait.get(1, TimeUnit.SECONDS));
      assertTrue(error.getCause() instanceof IllegalStateException);
      assertTrue(tasks.isEmpty());
    }
  }

  @Test
  void queuedPollTimesOutBeforeExecutorRunsAndDoesNotIssueGet() throws Exception {
    server.enqueue(batchJson("completed", "")); // must never be consumed
    Queue<Runnable> tasks = new ArrayDeque<>();
    ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
    try {
      BatchesAsyncService queued = new BatchesAsyncService(batches, tasks::add, scheduler);
      CompletableFuture<Batch> wait = queued.wait("batch_1", Duration.ofMillis(50));
      Runnable poll = tasks.remove();
      ExecutionException error =
          assertThrows(ExecutionException.class, () -> wait.get(1, TimeUnit.SECONDS));
      assertTrue(error.getCause() instanceof ApiTimeoutException);
      poll.run();
      assertEquals(0, server.getRequestCount(), "a poll started after the deadline must not GET");
    } finally {
      scheduler.shutdownNow();
    }
  }

  @Test
  void cancelStopsPolling() throws Exception {
    for (int i = 0; i < 20; i++) {
      server.enqueue(okJson("{\"id\":\"batch_1\",\"status\":\"in_progress\"}"));
    }
    CompletableFuture<Batch> future =
        asyncClient.batches().wait("batch_1", Duration.ofSeconds(60), RequestOptions.NONE);
    assertNotNull(server.takeRequest(5, TimeUnit.SECONDS));
    future.cancel(true);
    int countAtCancel = server.getRequestCount();
    Thread.sleep(3500);
    assertEquals(countAtCancel, server.getRequestCount(), "polling must stop after cancel");
  }

  @Test
  void waitBatchIdValidationMatchesGet() throws Exception {
    for (int i = 0; i < 6; i++) {
      server.enqueue(okJson("{\"id\":\"batch_1\",\"status\":\"completed\"}"));
    }
    // wait must reject bad ids with the same messages as get/cancel.
    for (String bad : Arrays.asList(null, "", " ")) {
      IllegalArgumentException e =
          assertThrows(
              IllegalArgumentException.class,
              () -> batches.wait(bad, Duration.ofSeconds(1), RequestOptions.NONE));
      assertEquals("batch_id must be a non-empty string", e.getMessage());
    }
    for (String bad : new String[] {".", ".."}) {
      // A zero budget must not turn an invalid id into a timeout, and the entry must
      // reject before any poll (the first get would otherwise carry the raw id).
      for (Duration budget : new Duration[] {Duration.ZERO, Duration.ofSeconds(1)}) {
        IllegalArgumentException e =
            assertThrows(
                IllegalArgumentException.class,
                () -> batches.wait(bad, budget, RequestOptions.NONE));
        assertEquals("batch_id must not be a relative path segment", e.getMessage());
      }
    }
    // The snapshot overload delegates to the string entry: a batch carrying a bad id
    // must be rejected the same way.
    for (String bad : new String[] {".", ".."}) {
      Batch snapshot = terminalSnapshot(bad);
      IllegalArgumentException e =
          assertThrows(
              IllegalArgumentException.class,
              () -> batches.wait(snapshot, Duration.ZERO, RequestOptions.NONE));
      assertEquals("batch_id must not be a relative path segment", e.getMessage());
    }
    assertEquals(0, server.getRequestCount());
  }

  @Test
  void asyncWaitBatchIdValidationMatchesSync() throws Exception {
    for (int i = 0; i < 8; i++) {
      server.enqueue(okJson("{\"id\":\"batch_1\",\"status\":\"completed\"}"));
    }
    for (String bad : Arrays.asList(null, "", " ")) {
      ExecutionException e =
          assertThrows(
              ExecutionException.class,
              () ->
                  asyncClient
                      .batches()
                      .wait(bad, Duration.ofSeconds(10), RequestOptions.NONE)
                      .get(5, TimeUnit.SECONDS));
      assertTrue(e.getCause() instanceof IllegalArgumentException, String.valueOf(e.getCause()));
      assertEquals("batch_id must be a non-empty string", e.getCause().getMessage());
    }
    // Dot segments must be rejected at the entry even when a zero budget would otherwise
    // time out first inside the wait scope, matching the sync entry exactly.
    for (String bad : new String[] {".", ".."}) {
      for (Duration budget : new Duration[] {Duration.ZERO, Duration.ofSeconds(10)}) {
        ExecutionException e =
            assertThrows(
                ExecutionException.class,
                () ->
                    asyncClient
                        .batches()
                        .wait(bad, budget, RequestOptions.NONE)
                        .get(5, TimeUnit.SECONDS));
        assertTrue(e.getCause() instanceof IllegalArgumentException, String.valueOf(e.getCause()));
        assertEquals("batch_id must not be a relative path segment", e.getCause().getMessage());
      }
    }
    assertEquals(0, server.getRequestCount());
  }

  private static Batch terminalSnapshot(String batchId) throws IOException {
    String idJson = batchId == null ? "null" : "\"" + batchId + "\"";
    return com.alibaba.dashscope.transport.JsonSupport.mapper()
        .readValue("{\"id\":" + idJson + ",\"status\":\"completed\"}", Batch.class);
  }
}
