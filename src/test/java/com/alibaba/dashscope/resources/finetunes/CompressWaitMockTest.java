// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.finetunes;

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
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.finetunes.CompressJob;
import com.alibaba.dashscope.types.finetunes.CompressJobCreateParams;
import com.alibaba.dashscope.types.finetunes.CompressJobList;
import com.alibaba.dashscope.types.finetunes.CompressJobListParams;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

/** MockWebServer tests for compress().jobs() wait semantics + async twins (spec §3). */
@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class CompressWaitMockTest {
  private MockWebServer server;
  private HttpTransport transport;
  private CompressJobsService jobs;
  private ExecutorService executor;
  private ScheduledExecutorService scheduler;
  private CompressJobsAsyncService asyncJobs;

  @BeforeEach
  void setUp() throws IOException {
    server = new MockWebServer();
    server.start();
    transport = transport(true);
    jobs = new CompressJobsService(transport, 10, 40);
    executor = Executors.newFixedThreadPool(2);
    scheduler = Executors.newSingleThreadScheduledExecutor();
    asyncJobs = new CompressJobsAsyncService(jobs, executor, scheduler, 10, 40);
  }

  @AfterEach
  void tearDown() throws IOException {
    executor.shutdownNow();
    scheduler.shutdownNow();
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

  private static MockResponse jobJson(String status, String extra) {
    return new MockResponse()
        .setResponseCode(200)
        .setBody("{\"output\":{\"job_id\":\"cj-1\",\"status\":\"" + status + "\"" + extra + "}}");
  }

  private static MockResponse okJson(String json) {
    return new MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody(json);
  }

  @Test
  void waitConvergesPendingRunningSucceeded() throws Exception {
    server.enqueue(jobJson("PENDING", ""));
    server.enqueue(jobJson("RUNNING", ""));
    server.enqueue(jobJson("SUCCEEDED", ",\"usage\":99,\"quantized_output\":\"q-out\""));
    CompressJob job = jobs.wait("cj-1", Duration.ofSeconds(10), RequestOptions.NONE);
    assertTrue(job.isSucceeded());
    assertEquals("q-out", job.getQuantizedOutput());
    assertEquals(3, server.getRequestCount());
  }

  @Test
  void failedRaisesWithErrorObjectDetailAndCodeFallback() {
    // Envelope has no code/message: both fall back to the job's error object.
    server.enqueue(
        jobJson("FAILED", ",\"error\":{\"code\":\"InternalError\",\"message\":\"gpu oom\"}"));
    ApiStatusException e =
        assertThrows(
            ApiStatusException.class,
            () -> jobs.wait("cj-1", Duration.ofSeconds(10), RequestOptions.NONE));
    assertTrue(e.getMessage().contains("gpu oom"));
    assertEquals("InternalError", e.getCode());
  }

  @Test
  void failedEnvelopeMessageWinsOverErrorObject() {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setBody(
                "{\"output\":{\"job_id\":\"cj-1\",\"status\":\"FAILED\","
                    + "\"error\":{\"code\":\"InternalError\",\"message\":\"inner\"}},"
                    + "\"code\":\"Throttling\",\"message\":\"outer\"}"));
    ApiStatusException e =
        assertThrows(
            ApiStatusException.class,
            () -> jobs.wait("cj-1", Duration.ofSeconds(10), RequestOptions.NONE));
    assertTrue(e.getMessage().contains("outer"));
    assertEquals("Throttling", e.getCode());
  }

  @Test
  void failedWithoutAnyDetailUsesFallbackMessage() {
    server.enqueue(jobJson("FAILED", ""));
    ApiStatusException e =
        assertThrows(
            ApiStatusException.class,
            () -> jobs.wait("cj-1", Duration.ofSeconds(10), RequestOptions.NONE));
    assertTrue(e.getMessage().contains("compress job cj-1 failed"));
  }

  @Test
  void canceledRaisesDashScopeException() {
    server.enqueue(jobJson("CANCELED", ""));
    DashScopeException e =
        assertThrows(
            DashScopeException.class,
            () -> jobs.wait("cj-1", Duration.ofSeconds(10), RequestOptions.NONE));
    assertTrue(e.getMessage().contains("compress job cj-1 was canceled while waiting"));
  }

  @Test
  void budgetExhaustionThrowsTimeoutWithJobId() {
    for (int i = 0; i < 50; i++) {
      server.enqueue(jobJson("RUNNING", ""));
    }
    ApiTimeoutException e =
        assertThrows(
            ApiTimeoutException.class,
            () -> jobs.wait("cj-1", Duration.ofMillis(150), RequestOptions.NONE));
    assertTrue(e.getMessage().contains("cj-1"));
  }

  @Test
  void raiseOnErrorFalseReturnsTerminalJobAndErrorEnvelope() throws Exception {
    transport.close();
    transport = transport(false);
    jobs = new CompressJobsService(transport, 10, 40);
    server.enqueue(jobJson("FAILED", ",\"error\":{\"message\":\"boom\"}"));
    CompressJob failed = jobs.wait("cj-1", Duration.ofSeconds(10), RequestOptions.NONE);
    assertTrue(failed.isFinished()); // no throw in compat mode
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setBody("{\"code\":\"InternalError\",\"message\":\"transport blew up\"}"));
    CompressJob envelope = jobs.wait("cj-1", Duration.ofSeconds(10), RequestOptions.NONE);
    assertTrue(envelope.isError()); // error envelope returns instead of polling to timeout
  }

  @Test
  void waitPollsRawIdWithoutDoubleEncoding() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setBody("{\"output\":{\"job_id\":\"ft/a\",\"status\":\"RUNNING\"}}"));
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setBody("{\"output\":{\"job_id\":\"ft/a\",\"status\":\"SUCCEEDED\"}}"));
    jobs.wait("ft/a", Duration.ofSeconds(10), RequestOptions.NONE);
    assertEquals(
        "/fine-tunes/compress/jobs/ft%2Fa", server.takeRequest(5, TimeUnit.SECONDS).getPath());
    // Second poll must encode the RAW id again — not ft%252Fa.
    assertEquals(
        "/fine-tunes/compress/jobs/ft%2Fa", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void waitFromSnapshotSkipsFirstFetch() throws Exception {
    server.enqueue(jobJson("SUCCEEDED", ""));
    CompressJob snapshot =
        JsonSupport.mapper()
            .convertValue(
                JsonSupport.mapper()
                    .createObjectNode()
                    .put("job_id", "cj-1")
                    .put("status", "RUNNING"),
                CompressJob.class);
    CompressJob done = jobs.wait(snapshot, Duration.ofSeconds(10), RequestOptions.NONE);
    assertTrue(done.isSucceeded());
    assertEquals(1, server.getRequestCount());
  }

  @Test
  void waitRejectsEmptyId() {
    assertThrows(
        IllegalArgumentException.class,
        () -> jobs.wait(" ", Duration.ofSeconds(1), RequestOptions.NONE));
    assertThrows(
        IllegalArgumentException.class,
        () -> jobs.wait((CompressJob) null, Duration.ofSeconds(1), RequestOptions.NONE));
  }

  @Test
  void asyncCrudMirrorsSync() throws Exception {
    server.enqueue(okJson("{\"output\":{\"job_id\":\"cj-1\",\"status\":\"PENDING\"}}"));
    CompressJob created =
        asyncJobs
            .create(
                CompressJobCreateParams.builder().model("m").templateId("t").build(),
                RequestOptions.NONE)
            .get(5, TimeUnit.SECONDS);
    assertEquals("cj-1", created.getJobId());
    server.enqueue(okJson("{\"output\":{\"jobs\":[{\"job_id\":\"cj-1\"}],\"total\":20}}"));
    CompressJobList page =
        asyncJobs
            .list(CompressJobListParams.builder().build(), RequestOptions.NONE)
            .get(5, TimeUnit.SECONDS);
    assertEquals(20, page.getTotalCount());
    assertEquals(1, page.getJobs().size());
    // Async-fetched page refuses sync traversal, offers async.
    assertThrows(IllegalStateException.class, page::nextPage);
    server.enqueue(okJson("{\"output\":{\"status\":\"CANCELED\"}}"));
    assertEquals(
        "CANCELED",
        asyncJobs.cancel("cj-1", RequestOptions.NONE).get(5, TimeUnit.SECONDS).getStatus());
    server.enqueue(okJson("{\"output\":{\"logs\":\"x\"}}"));
    assertEquals(
        "x",
        asyncJobs.logs("cj-1", 0, 100, RequestOptions.NONE).get(5, TimeUnit.SECONDS).getContent());
  }

  @Test
  void asyncFetchDelegatesToGet() throws Exception {
    server.enqueue(okJson("{\"output\":{\"job_id\":\"cj-1\",\"status\":\"RUNNING\"}}"));
    CompressJob job = asyncJobs.fetch("cj/1 a", RequestOptions.NONE).get(5, TimeUnit.SECONDS);
    assertEquals("cj-1", job.getJobId());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("GET", request.getMethod());
    assertEquals("/fine-tunes/compress/jobs/cj%2F1%20a", request.getPath());
    assertEquals(1, server.getRequestCount());
  }

  @Test
  void asyncListWalksPagesAsync() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"jobs\":[{\"job_id\":\"j1\"}],\"page_no\":1,\"page_size\":1,\"total\":2}}"));
    server.enqueue(
        okJson(
            "{\"output\":{\"jobs\":[{\"job_id\":\"j2\"}],\"page_no\":2,\"page_size\":1,\"total\":2}}"));
    CompressJobList first =
        asyncJobs
            .list(
                CompressJobListParams.builder().pageNo(1).pageSize(1).build(), RequestOptions.NONE)
            .get(5, TimeUnit.SECONDS);
    List<String> ids = new ArrayList<>();
    first
        .iterPagesAsync(p -> p.getJobs().forEach(j -> ids.add(j.getJobId())))
        .get(5, TimeUnit.SECONDS);
    assertEquals(Arrays.asList("j1", "j2"), ids);
  }

  @Test
  void waitAsyncConvergesViaScheduler() throws Exception {
    server.enqueue(okJson("{\"output\":{\"job_id\":\"cj-1\",\"status\":\"RUNNING\"}}"));
    server.enqueue(okJson("{\"output\":{\"job_id\":\"cj-1\",\"status\":\"SUCCEEDED\"}}"));
    CompressJob done =
        asyncJobs
            .wait("cj-1", Duration.ofSeconds(10), RequestOptions.NONE)
            .get(5, TimeUnit.SECONDS);
    assertTrue(done.isSucceeded());
    assertEquals(2, server.getRequestCount());
  }

  @Test
  void waitAsyncFailedCompletesExceptionally() {
    server.enqueue(
        okJson(
            "{\"output\":{\"job_id\":\"cj-1\",\"status\":\"FAILED\","
                + "\"error\":{\"message\":\"boom\"}}}"));
    ExecutionException e =
        assertThrows(
            ExecutionException.class,
            () ->
                asyncJobs
                    .wait("cj-1", Duration.ofSeconds(10), RequestOptions.NONE)
                    .get(5, TimeUnit.SECONDS));
    assertTrue(e.getCause() instanceof ApiStatusException);
    assertTrue(e.getCause().getMessage().contains("boom"));
  }

  @Test
  void closeStopsPolling() throws Exception {
    for (int i = 0; i < 100; i++) {
      server.enqueue(okJson("{\"output\":{\"job_id\":\"cj-1\",\"status\":\"RUNNING\"}}"));
    }
    CompletableFuture<CompressJob> pending =
        asyncJobs.wait("cj-1", Duration.ofSeconds(30), RequestOptions.NONE);
    Thread.sleep(150); // let the first polls land
    asyncJobs.close();
    assertThrows(ExecutionException.class, () -> pending.get(5, TimeUnit.SECONDS));
    Thread.sleep(150); // a poll already in flight when close() ran may still land; let it settle
    int settled = server.getRequestCount();
    Thread.sleep(200);
    assertEquals(settled, server.getRequestCount()); // chain stopped, no further polls
  }

  @Test
  void cancelBeforeQueuedPollStartsPreventsGet() {
    server.enqueue(jobJson("SUCCEEDED", ""));
    Queue<Runnable> tasks = new ArrayDeque<>();
    CompressJobsAsyncService queued = new CompressJobsAsyncService(jobs, tasks::add, scheduler);
    CompletableFuture<CompressJob> wait =
        queued.wait("cj-1", Duration.ofSeconds(5), RequestOptions.NONE);
    Runnable poll = tasks.remove();
    assertTrue(wait.cancel(true));
    poll.run();
    assertEquals(0, server.getRequestCount());
    assertTrue(wait.isCancelled());
  }

  @Test
  void queuedPollTimesOutBeforeExecutorRunsAndDoesNotIssueGet() throws Exception {
    server.enqueue(jobJson("SUCCEEDED", "")); // must never be consumed
    Queue<Runnable> tasks = new ArrayDeque<>();
    CompressJobsAsyncService queued = new CompressJobsAsyncService(jobs, tasks::add, scheduler);
    CompletableFuture<CompressJob> wait =
        queued.wait("cj-1", Duration.ofMillis(50), RequestOptions.NONE);
    Runnable poll = tasks.remove();
    ExecutionException error =
        assertThrows(ExecutionException.class, () -> wait.get(1, TimeUnit.SECONDS));
    assertTrue(error.getCause() instanceof ApiTimeoutException);
    poll.run();
    assertEquals(0, server.getRequestCount(), "a poll started after the deadline must not GET");
  }

  @Test
  void cancelStopsPolling() throws Exception {
    for (int i = 0; i < 100; i++) {
      server.enqueue(okJson("{\"output\":{\"job_id\":\"cj-1\",\"status\":\"RUNNING\"}}"));
    }
    CompletableFuture<CompressJob> pending =
        asyncJobs.wait("cj-1", Duration.ofSeconds(30), RequestOptions.NONE);
    Thread.sleep(150);
    pending.cancel(true);
    Thread.sleep(150); // a poll already in flight when cancel() ran may still land; let it settle
    int settled = server.getRequestCount();
    Thread.sleep(200);
    assertEquals(settled, server.getRequestCount());
  }

  @Test
  void waitJobIdValidationMatchesGet() {
    for (int i = 0; i < 6; i++) {
      server.enqueue(okJson("{\"output\":{\"job_id\":\"cj-1\",\"status\":\"SUCCEEDED\"}}"));
    }
    // wait must reject bad ids with the same messages as get/cancel/delete/logs.
    for (String bad : Arrays.asList(null, "", " ")) {
      IllegalArgumentException e =
          assertThrows(
              IllegalArgumentException.class,
              () -> jobs.wait(bad, Duration.ofSeconds(1), RequestOptions.NONE));
      assertEquals("job_id must be a non-empty string", e.getMessage());
    }
    for (String bad : new String[] {".", ".."}) {
      IllegalArgumentException e =
          assertThrows(
              IllegalArgumentException.class,
              () -> jobs.wait(bad, Duration.ofSeconds(1), RequestOptions.NONE));
      assertEquals("job_id must not be a relative path segment", e.getMessage());
    }
    assertEquals(0, server.getRequestCount());
  }

  @Test
  void waitSnapshotRejectsInvalidJobIdBeforeIo() throws Exception {
    for (int i = 0; i < 6; i++) {
      server.enqueue(okJson("{\"output\":{\"job_id\":\"cj-1\",\"status\":\"SUCCEEDED\"}}"));
    }
    // A terminal snapshot never reaches get: wait must reject bad ids at its own entry.
    for (String bad : Arrays.asList(null, "", " ")) {
      CompressJob snapshot = terminalSnapshot(bad);
      IllegalArgumentException e =
          assertThrows(
              IllegalArgumentException.class,
              () -> jobs.wait(snapshot, Duration.ofSeconds(1), RequestOptions.NONE));
      assertEquals("job_id must be a non-empty string", e.getMessage());
    }
    for (String bad : new String[] {".", ".."}) {
      CompressJob snapshot = terminalSnapshot(bad);
      IllegalArgumentException e =
          assertThrows(
              IllegalArgumentException.class,
              () -> jobs.wait(snapshot, Duration.ofSeconds(1), RequestOptions.NONE));
      assertEquals("job_id must not be a relative path segment", e.getMessage());
    }
    IllegalArgumentException e =
        assertThrows(
            IllegalArgumentException.class,
            () -> jobs.wait((CompressJob) null, Duration.ofSeconds(1), RequestOptions.NONE));
    assertEquals("compress job required", e.getMessage());
    assertEquals(0, server.getRequestCount());
  }

  private static CompressJob terminalSnapshot(String jobId) throws IOException {
    String idJson = jobId == null ? "null" : "\"" + jobId + "\"";
    return JsonSupport.mapper()
        .readValue("{\"job_id\":" + idJson + ",\"status\":\"SUCCEEDED\"}", CompressJob.class);
  }

  @Test
  void asyncWaitJobIdValidationMatchesSync() {
    for (int i = 0; i < 8; i++) {
      server.enqueue(okJson("{\"output\":{\"job_id\":\"cj-1\",\"status\":\"SUCCEEDED\"}}"));
    }
    for (String bad : Arrays.asList(null, "", " ")) {
      ExecutionException e =
          assertThrows(
              ExecutionException.class,
              () ->
                  asyncJobs
                      .wait(bad, Duration.ofSeconds(10), RequestOptions.NONE)
                      .get(5, TimeUnit.SECONDS));
      assertTrue(e.getCause() instanceof IllegalArgumentException, String.valueOf(e.getCause()));
      assertEquals("job_id must be a non-empty string", e.getCause().getMessage());
    }
    // Dot segments must be rejected at the entry even when a zero budget would otherwise
    // time out first inside schedulePoll.
    for (String bad : new String[] {".", ".."}) {
      for (Duration budget : new Duration[] {Duration.ZERO, Duration.ofSeconds(10)}) {
        ExecutionException e =
            assertThrows(
                ExecutionException.class,
                () -> asyncJobs.wait(bad, budget, RequestOptions.NONE).get(5, TimeUnit.SECONDS));
        assertTrue(e.getCause() instanceof IllegalArgumentException, String.valueOf(e.getCause()));
        assertEquals("job_id must not be a relative path segment", e.getCause().getMessage());
      }
    }
    // Legacy null-scheduler wiring must report the same messages as the scheduler path.
    CompressJobsAsyncService blocking = new CompressJobsAsyncService(jobs, executor, null);
    ExecutionException e =
        assertThrows(
            ExecutionException.class,
            () ->
                blocking
                    .wait("", Duration.ofSeconds(10), RequestOptions.NONE)
                    .get(5, TimeUnit.SECONDS));
    assertTrue(e.getCause() instanceof IllegalArgumentException, String.valueOf(e.getCause()));
    assertEquals("job_id must be a non-empty string", e.getCause().getMessage());
    assertEquals(0, server.getRequestCount());
  }

  @Test
  void asyncWaitSnapshotRejectsInvalidJobIdBeforeIo() throws Exception {
    for (int i = 0; i < 8; i++) {
      server.enqueue(okJson("{\"output\":{\"job_id\":\"cj-1\",\"status\":\"SUCCEEDED\"}}"));
    }
    for (String bad : Arrays.asList(null, "", " ")) {
      CompressJob snapshot = terminalSnapshot(bad);
      ExecutionException e =
          assertThrows(
              ExecutionException.class,
              () ->
                  asyncJobs
                      .wait(snapshot, Duration.ofSeconds(10), RequestOptions.NONE)
                      .get(5, TimeUnit.SECONDS));
      assertTrue(e.getCause() instanceof IllegalArgumentException, String.valueOf(e.getCause()));
      assertEquals("job_id must be a non-empty string", e.getCause().getMessage());
    }
    for (String bad : new String[] {".", ".."}) {
      CompressJob snapshot = terminalSnapshot(bad);
      ExecutionException e =
          assertThrows(
              ExecutionException.class,
              () ->
                  asyncJobs
                      .wait(snapshot, Duration.ZERO, RequestOptions.NONE)
                      .get(5, TimeUnit.SECONDS));
      assertTrue(e.getCause() instanceof IllegalArgumentException, String.valueOf(e.getCause()));
      assertEquals("job_id must not be a relative path segment", e.getCause().getMessage());
    }
    ExecutionException e =
        assertThrows(
            ExecutionException.class,
            () ->
                asyncJobs
                    .wait((CompressJob) null, Duration.ofSeconds(10), RequestOptions.NONE)
                    .get(5, TimeUnit.SECONDS));
    assertTrue(e.getCause() instanceof IllegalArgumentException, String.valueOf(e.getCause()));
    assertEquals("compress job required", e.getCause().getMessage());
    assertEquals(0, server.getRequestCount());
  }

  @Test
  void nullSchedulerFallsBackToBlockingWait() throws Exception {
    CompressJobsAsyncService blocking = new CompressJobsAsyncService(jobs, executor, null);
    server.enqueue(okJson("{\"output\":{\"job_id\":\"cj-1\",\"status\":\"SUCCEEDED\"}}"));
    assertTrue(
        blocking
            .wait("cj-1", Duration.ofSeconds(10), RequestOptions.NONE)
            .get(5, TimeUnit.SECONDS)
            .isSucceeded());
  }
}
