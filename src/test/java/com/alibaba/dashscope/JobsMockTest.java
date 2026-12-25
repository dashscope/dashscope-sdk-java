// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.config.ConfigResolver;
import com.alibaba.dashscope.errors.ApiTimeoutException;
import com.alibaba.dashscope.resources.jobs.Job;
import com.alibaba.dashscope.resources.jobs.JobsService;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.types.common.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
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
class JobsMockTest {
  private MockWebServer server;
  private HttpTransport transport;
  private JobsService jobs;

  @BeforeEach
  void setUp() throws IOException {
    server = new MockWebServer();
    server.start();
    transport =
        new HttpTransport(
            ConfigResolver.resolve(
                ClientOptions.builder()
                    .apiKey("test-key")
                    .baseUrl(server.url("/").toString())
                    .maxRetries(0)
                    .build()));
    jobs = new JobsService(transport, "test");
  }

  @AfterEach
  void tearDown() throws IOException {
    transport.close();
    server.shutdown();
  }

  private static MockResponse jobJson(String taskId, String status) {
    return new MockResponse()
        .setHeader("Content-Type", "application/json")
        .setBody(
            "{\"request_id\":\"req-1\",\"output\":{\"task_id\":\""
                + taskId
                + "\",\"task_status\":\""
                + status
                + "\"}}");
  }

  @Test
  void createSendsAsyncHeaderAndParsesJob() throws Exception {
    server.enqueue(jobJson("task-123", "PENDING"));
    ObjectMapper mapper = new ObjectMapper();
    Job job =
        jobs.create(
            "/services/audio/asr/transcription", mapper.createObjectNode().put("model", "m"), null);
    assertEquals("task-123", job.getTaskId());
    assertEquals("PENDING", job.getTaskStatus());
    assertFalse(job.isFinished());
    assertEquals("req-1", job.getRequestId());

    RecordedRequest request = server.takeRequest();
    assertEquals("enable", request.getHeader("X-DashScope-Async"));
    assertEquals("Bearer test-key", request.getHeader("Authorization"));
  }

  @Test
  void fetchHitsTasksEndpoint() throws Exception {
    server.enqueue(jobJson("task-9", "SUCCEEDED"));
    Job job = jobs.fetch("task-9", null);
    assertTrue(job.isSucceeded());
    assertTrue(job.isFinished());

    RecordedRequest request = server.takeRequest();
    assertEquals("GET", request.getMethod());
    assertEquals("/tasks/task-9", request.getPath());
  }

  @Test
  void waitPollsUntilTerminal() throws Exception {
    server.enqueue(jobJson("task-1", "PENDING"));
    server.enqueue(jobJson("task-1", "RUNNING"));
    server.enqueue(jobJson("task-1", "SUCCEEDED"));
    Job job = jobs.wait("task-1", Duration.ofSeconds(30), null);
    assertTrue(job.isSucceeded());
    assertEquals(3, server.getRequestCount());
  }

  @Test
  void nonAudioWaitReturnsOriginalQueryErrorWhenRaiseOnErrorFalse() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(400)
            .setHeader("Content-Type", "application/json")
            .setBody(
                "{\"code\":\"InvalidParameter\",\"message\":\"task is unavailable\","
                    + "\"request_id\":\"image-query-error\"}"));
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/json")
            .setBody(
                "{\"output\":{\"task_id\":\"image-recovered\",\"task_status\":\"SUCCEEDED\","
                    + "\"results\":[{\"url\":\"http://localhost/result.png\"}]},"
                    + "\"request_id\":\"image-query-recovered\"}"));

    try (HttpTransport laxTransport =
        new HttpTransport(
            ConfigResolver.resolve(
                ClientOptions.builder()
                    .apiKey("test-key")
                    .baseUrl(server.url("/").toString())
                    .timeout(Duration.ofSeconds(2))
                    .maxRetries(0)
                    .raiseOnError(false)
                    .build()))) {
      JobsService imageJobs = new JobsService(laxTransport, "images");
      Job job =
          assertTimeoutPreemptively(
              Duration.ofSeconds(6),
              () -> imageJobs.wait("image-recovered", Duration.ofSeconds(4), RequestOptions.NONE));

      assertFalse(job.isSucceeded());
      assertTrue(job.isError());
      assertEquals("InvalidParameter", job.getCode());
      assertEquals("task is unavailable", job.getMessage());
      assertEquals("image-query-error", job.getRequestId());
      assertEquals(400, job.getStatusCode());
      assertEquals(1, server.getRequestCount());
      RecordedRequest first = server.takeRequest(1, TimeUnit.SECONDS);
      assertNotNull(first);
      assertEquals("GET", first.getMethod());
      assertEquals("/tasks/image-recovered", first.getPath());
      // The queued success must not replace the original query failure.
    }
  }

  @Test
  void nonAudioMessageOnlyResponseIsAnError() {
    server.enqueue(
        new MockResponse()
            .setHeader("Content-Type", "application/json")
            .setBody("{\"error\":{\"message\":\"bad\"},\"request_id\":\"no-code-image\"}"));
    try (HttpTransport laxTransport =
        new HttpTransport(
            ConfigResolver.resolve(
                ClientOptions.builder()
                    .apiKey("test-key")
                    .baseUrl(server.url("/").toString())
                    .maxRetries(0)
                    .raiseOnError(false)
                    .build()))) {
      Job job = new JobsService(laxTransport, "images").fetch("task", RequestOptions.NONE);
      assertTrue(job.isError());
      assertEquals("bad", job.getMessage());
      assertEquals("no-code-image", job.getRequestId());
      assertEquals(1, server.getRequestCount());
    }
  }

  @Test
  void waitPreservesBusinessErrorFramesForEveryModule() throws Exception {
    try (HttpTransport laxTransport =
        new HttpTransport(
            ConfigResolver.resolve(
                ClientOptions.builder()
                    .apiKey("test-key")
                    .baseUrl(server.url("/").toString())
                    .maxRetries(0)
                    .raiseOnError(false)
                    .build()))) {
      int expectedRequests = 0;
      for (String module : new String[] {"audio", "images", "videos", "test"}) {
        for (String error :
            new String[] {
              "\"code\":\"InvalidParameter\",\"message\":\"bad\"",
              "\"error\":{\"type\":\"InvalidParameter\",\"message\":\"bad\"}",
              "\"error\":{\"message\":\"bad\"}"
            }) {
          server.enqueue(
              new MockResponse()
                  .setHeader("Content-Type", "application/json")
                  .setHeader("X-Request-Id", "header-id")
                  .setBody("{" + error + ",\"request_id\":\"original-error\"}"));
          Job job =
              new JobsService(laxTransport, module).wait("task", Duration.ofMillis(200), null);
          assertTrue(job.isError(), module);
          assertEquals("bad", job.getMessage());
          assertEquals("original-error", job.getRequestId());
          assertEquals(200, job.getStatusCode());
          assertEquals("header-id", job.getHeaders().get("X-Request-Id"));
          assertEquals(++expectedRequests, server.getRequestCount());
          assertNotNull(server.takeRequest(1, TimeUnit.SECONDS));
        }
      }
    }
  }

  @Test
  void waitTimesOutWithApiTimeout() {
    for (int i = 0; i < 20; i++) {
      server.enqueue(jobJson("task-1", "RUNNING"));
    }
    ApiTimeoutException e =
        assertThrows(
            ApiTimeoutException.class, () -> jobs.wait("task-1", Duration.ofMillis(1500), null));
    assertTrue(e.getMessage().contains("task-1"));
  }

  @Test
  void waitTimeoutBoundsAnInFlightPoll() {
    server.enqueue(
        jobJson("task-slow", "RUNNING").setBodyDelay(5, java.util.concurrent.TimeUnit.SECONDS));
    long started = System.nanoTime();

    // The in-flight poll hits its budget-bounded call timeout; the reported failure must be a
    // wait timeout carrying the task id, not the context-free transport-level timeout message.
    ApiTimeoutException e =
        assertThrows(
            ApiTimeoutException.class,
            () -> jobs.wait("task-slow", Duration.ofMillis(150), RequestOptions.NONE));
    assertTrue(e.getMessage().contains("task-slow"), e.getMessage());

    long elapsedMillis = Duration.ofNanos(System.nanoTime() - started).toMillis();
    assertTrue(elapsedMillis < 2000, "wait exceeded its total budget: " + elapsedMillis + "ms");
  }

  @Test
  void cancelPostsToCancelEndpoint() throws Exception {
    server.enqueue(jobJson("task-2", "CANCELED"));
    Job job = jobs.cancel("task-2", null);
    assertEquals("CANCELED", job.getTaskStatus());

    RecordedRequest request = server.takeRequest();
    assertEquals("POST", request.getMethod());
    assertEquals("/tasks/task-2/cancel", request.getPath());
  }

  @Test
  void listParsesPage() throws Exception {
    server.enqueue(
        new MockResponse()
            .setHeader("Content-Type", "application/json")
            .setBody(
                "{\"request_id\":\"req-2\",\"output\":{\"data\":["
                    + "{\"task_id\":\"t-1\",\"task_status\":\"SUCCEEDED\"},"
                    + "{\"task_id\":\"t-2\",\"task_status\":\"RUNNING\"}],"
                    + "\"total\":2,\"page_no\":1,\"page_size\":20}}"));
    Map<String, String> query = new HashMap<>();
    query.put("page_no", "1");
    query.put("page_size", "20");
    Page<Job> page = jobs.list(query, null);
    assertEquals(2, page.getItems().size());
    assertEquals(2, page.getTotalCount());
    assertEquals(1, page.getPageNo());
    assertEquals("t-1", page.getItems().get(0).getTaskId());
    assertTrue(page.getItems().get(0).isSucceeded());

    RecordedRequest request = server.takeRequest();
    assertEquals("GET", request.getMethod());
    assertNotNull(request.getPath());
    assertTrue(request.getPath().startsWith("/tasks?"));
    assertTrue(request.getPath().contains("page_no=1"));
  }

  @Test
  void listParsesTopLevelDataPage() throws Exception {
    // Real GET /tasks wire shape: the page sits at the top level, without an output wrapper
    // (2.x AsyncTaskListResult / DashScopeResult.handleDataField parity).
    server.enqueue(
        new MockResponse()
            .setHeader("Content-Type", "application/json")
            .setBody(
                "{\"request_id\":\"req-top\",\"data\":["
                    + "{\"task_id\":\"t-1\",\"task_status\":\"SUCCEEDED\"},"
                    + "{\"task_id\":\"t-2\",\"task_status\":\"RUNNING\"}],"
                    + "\"total\":7,\"total_page\":4,\"page_no\":2,\"page_size\":2}"));
    Map<String, String> query = new HashMap<>();
    query.put("page_no", "2");
    query.put("page_size", "2");
    Page<Job> page = jobs.list(query, null);
    assertEquals(2, page.getItems().size());
    assertEquals(7, page.getTotalCount());
    assertEquals(2, page.getPageNo());
    assertEquals(2, page.getPageSize());
    assertEquals("t-1", page.getItems().get(0).getTaskId());
    assertTrue(page.getItems().get(0).isSucceeded());
    assertEquals("req-top", page.getRequestId());
  }

  @Test
  void jobIdAliasIsHonored() throws Exception {
    server.enqueue(
        new MockResponse()
            .setHeader("Content-Type", "application/json")
            .setBody(
                "{\"request_id\":\"req-3\",\"output\":{\"job_id\":\"job-7\","
                    + "\"task_status\":\"SUCCEEDED\"}}"));
    Job job = jobs.fetch("job-7", null);
    assertEquals("job-7", job.getTaskId());
    assertTrue(job.isSucceeded());
  }
}
