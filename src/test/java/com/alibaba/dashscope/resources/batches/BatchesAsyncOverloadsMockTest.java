// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.batches;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.DashScopeAsyncClient;
import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.batches.Batch;
import com.alibaba.dashscope.types.batches.BatchCreateParams;
import com.alibaba.dashscope.types.batches.BatchFile;
import com.alibaba.dashscope.types.batches.BatchFile.FileDeletion;
import com.alibaba.dashscope.types.batches.BatchFileListParams;
import com.alibaba.dashscope.types.batches.BatchFileUploadParams;
import com.alibaba.dashscope.types.batches.BatchListParams;
import com.alibaba.dashscope.types.batches.FileContent;
import com.alibaba.dashscope.types.common.AsyncCursorPage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

/**
 * Async batches/files must offer the same no-options convenience overloads as the sync services
 * (delegating with {@link RequestOptions#NONE}), so callers never have to pass options explicitly.
 */
@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class BatchesAsyncOverloadsMockTest {
  @TempDir Path tempDir;
  private MockWebServer server;
  private DashScopeAsyncClient asyncClient;

  @BeforeEach
  void setUp() throws IOException {
    server = new MockWebServer();
    server.start();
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
    server.shutdown();
  }

  private static MockResponse okJson(String json) {
    return new MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody(json);
  }

  private static Batch batchFromJson(String json) {
    return JsonSupport.mapper().convertValue(JsonSupport.readTree(json), Batch.class);
  }

  @Test
  void createWithoutOptions() throws Exception {
    server.enqueue(okJson("{\"id\":\"batch_1\",\"status\":\"validating\"}"));
    Batch batch =
        asyncClient
            .batches()
            .create(
                BatchCreateParams.builder()
                    .inputFileId("file-abc")
                    .endpoint("/v1/chat/completions")
                    .build())
            .get(10, TimeUnit.SECONDS);
    assertEquals("batch_1", batch.getId());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("POST", request.getMethod());
    assertEquals("/batches", request.getPath());
  }

  @Test
  void getWithoutOptions() throws Exception {
    server.enqueue(okJson("{\"id\":\"batch_1\",\"status\":\"completed\"}"));
    Batch batch = asyncClient.batches().get("batch_1").get(10, TimeUnit.SECONDS);
    assertEquals("completed", batch.getStatus());
    assertEquals("/batches/batch_1", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void cancelWithoutOptions() throws Exception {
    server.enqueue(okJson("{\"id\":\"batch_1\",\"status\":\"cancelling\"}"));
    Batch batch = asyncClient.batches().cancel("batch_1").get(10, TimeUnit.SECONDS);
    assertEquals("cancelling", batch.getStatus());
    assertEquals("/batches/batch_1/cancel", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void listWithoutOptionsPagesForward() throws Exception {
    server.enqueue(
        okJson(
            "{\"object\":\"list\",\"data\":[{\"id\":\"b1\"}],\"last_id\":\"b1\",\"has_more\":true}"));
    server.enqueue(
        okJson(
            "{\"object\":\"list\",\"data\":[{\"id\":\"b2\"}],\"last_id\":\"b2\",\"has_more\":false}"));
    AsyncCursorPage<Batch> page =
        asyncClient
            .batches()
            .list(BatchListParams.builder().limit(1).build())
            .get(10, TimeUnit.SECONDS);
    assertTrue(page.hasNextPage());
    AsyncCursorPage<Batch> next = page.nextPageAsync().get(10, TimeUnit.SECONDS);
    assertEquals("b2", next.getData().get(0).getId());
    assertFalse(next.hasNextPage());
    assertTrue(server.takeRequest(5, TimeUnit.SECONDS).getPath().contains("limit=1"));
    assertTrue(server.takeRequest(5, TimeUnit.SECONDS).getPath().contains("after=b1"));
  }

  @Test
  void downloadOutputByIdWithoutOptions() throws Exception {
    server.enqueue(
        okJson("{\"id\":\"batch_1\",\"status\":\"completed\",\"output_file_id\":\"file-out\"}"));
    server.enqueue(new MockResponse().setResponseCode(200).setBody("{\"result\":1}\n"));
    FileContent content = asyncClient.batches().downloadOutput("batch_1").get(10, TimeUnit.SECONDS);
    assertEquals("{\"result\":1}\n", content.text());
    assertEquals("/batches/batch_1", server.takeRequest(5, TimeUnit.SECONDS).getPath());
    assertEquals("/files/file-out/content", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void downloadOutputFromBatchWithoutOptions() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody("{\"result\":1}\n"));
    Batch batch =
        batchFromJson(
            "{\"id\":\"batch_1\",\"status\":\"completed\",\"output_file_id\":\"file-out\"}");
    FileContent content = asyncClient.batches().downloadOutput(batch).get(10, TimeUnit.SECONDS);
    assertEquals("{\"result\":1}\n", content.text());
    assertEquals(1, server.getRequestCount());
    assertEquals("/files/file-out/content", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void downloadErrorByIdWithoutOptions() throws Exception {
    server.enqueue(
        okJson("{\"id\":\"batch_1\",\"status\":\"completed\",\"error_file_id\":\"file-err\"}"));
    server.enqueue(new MockResponse().setResponseCode(200).setBody("{\"error_line\":1}\n"));
    FileContent content = asyncClient.batches().downloadError("batch_1").get(10, TimeUnit.SECONDS);
    assertEquals("{\"error_line\":1}\n", content.text());
    assertEquals("/batches/batch_1", server.takeRequest(5, TimeUnit.SECONDS).getPath());
    assertEquals("/files/file-err/content", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void downloadErrorFromBatchWithoutOptions() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody("{\"error_line\":1}\n"));
    Batch batch =
        batchFromJson(
            "{\"id\":\"batch_1\",\"status\":\"completed\",\"error_file_id\":\"file-err\"}");
    FileContent content = asyncClient.batches().downloadError(batch).get(10, TimeUnit.SECONDS);
    assertEquals("{\"error_line\":1}\n", content.text());
    assertEquals(1, server.getRequestCount());
    assertEquals("/files/file-err/content", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void waitByIdWithoutOptions() throws Exception {
    server.enqueue(okJson("{\"id\":\"batch_1\",\"status\":\"completed\"}"));
    Batch batch = asyncClient.batches().wait("batch_1").get(10, TimeUnit.SECONDS);
    assertTrue(batch.isSucceeded());
    assertEquals("/batches/batch_1", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void waitByIdWithTimeoutWithoutOptions() throws Exception {
    server.enqueue(okJson("{\"id\":\"batch_1\",\"status\":\"completed\"}"));
    Batch batch =
        asyncClient.batches().wait("batch_1", Duration.ofSeconds(10)).get(10, TimeUnit.SECONDS);
    assertTrue(batch.isSucceeded());
  }

  @Test
  void waitByBatchWithoutOptions() throws Exception {
    server.enqueue(okJson("{\"id\":\"batch_1\",\"status\":\"completed\"}"));
    Batch batch =
        asyncClient
            .batches()
            .wait(batchFromJson("{\"id\":\"batch_1\",\"status\":\"in_progress\"}"))
            .get(10, TimeUnit.SECONDS);
    assertTrue(batch.isSucceeded());
  }

  @Test
  void waitByBatchWithTimeoutWithoutOptions() throws Exception {
    server.enqueue(okJson("{\"id\":\"batch_1\",\"status\":\"completed\"}"));
    Batch batch =
        asyncClient
            .batches()
            .wait(
                batchFromJson("{\"id\":\"batch_1\",\"status\":\"in_progress\"}"),
                Duration.ofSeconds(10))
            .get(10, TimeUnit.SECONDS);
    assertTrue(batch.isSucceeded());
  }

  @Test
  void waitByBatchWithOptionsOnly() throws Exception {
    server.enqueue(okJson("{\"id\":\"batch_1\",\"status\":\"completed\"}"));
    Batch batch =
        asyncClient
            .batches()
            .wait(
                batchFromJson("{\"id\":\"batch_1\",\"status\":\"in_progress\"}"),
                RequestOptions.NONE)
            .get(10, TimeUnit.SECONDS);
    assertTrue(batch.isSucceeded());
  }

  @Test
  void filesUploadWithoutOptions() throws Exception {
    Path file = tempDir.resolve("input.jsonl");
    Files.write(file, "{\"custom_id\":\"1\"}\n".getBytes(StandardCharsets.UTF_8));
    server.enqueue(okJson("{\"id\":\"file-abc\",\"purpose\":\"batch\"}"));
    BatchFile result =
        asyncClient
            .batches()
            .files()
            .upload(BatchFileUploadParams.builder().filePath(file).build())
            .get(10, TimeUnit.SECONDS);
    assertEquals("file-abc", result.getId());
    assertEquals("/files", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void filesContentWithoutOptions() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody("{\"a\":1}\n"));
    FileContent content =
        asyncClient.batches().files().content("file-abc").get(10, TimeUnit.SECONDS);
    assertEquals("{\"a\":1}\n", content.text());
    assertEquals("/files/file-abc/content", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void filesGetWithoutOptions() throws Exception {
    server.enqueue(okJson("{\"id\":\"file-abc\"}"));
    BatchFile file = asyncClient.batches().files().get("file-abc").get(10, TimeUnit.SECONDS);
    assertEquals("file-abc", file.getId());
    assertEquals("/files/file-abc", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void filesDeleteWithoutOptions() throws Exception {
    server.enqueue(okJson("{\"id\":\"file-abc\",\"object\":\"file\",\"deleted\":true}"));
    FileDeletion deletion =
        asyncClient.batches().files().delete("file-abc").get(10, TimeUnit.SECONDS);
    assertTrue(deletion.getDeleted());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("DELETE", request.getMethod());
    assertEquals("/files/file-abc", request.getPath());
  }

  @Test
  void filesListWithoutOptionsPagesForward() throws Exception {
    server.enqueue(
        okJson(
            "{\"object\":\"list\",\"data\":[{\"id\":\"f1\"}],\"last_id\":\"f1\",\"has_more\":true}"));
    server.enqueue(
        okJson(
            "{\"object\":\"list\",\"data\":[{\"id\":\"f2\"}],\"last_id\":\"f2\",\"has_more\":false}"));
    AsyncCursorPage<BatchFile> page =
        asyncClient
            .batches()
            .files()
            .list(BatchFileListParams.builder().limit(1).build())
            .get(10, TimeUnit.SECONDS);
    assertTrue(page.hasNextPage());
    AsyncCursorPage<BatchFile> next = page.nextPageAsync().get(10, TimeUnit.SECONDS);
    assertEquals("f2", next.getData().get(0).getId());
    assertTrue(server.takeRequest(5, TimeUnit.SECONDS).getPath().contains("limit=1"));
    assertTrue(server.takeRequest(5, TimeUnit.SECONDS).getPath().contains("after=f1"));
  }

  @Test
  void openaiFilesGetWithoutOptions() throws Exception {
    server.enqueue(okJson("{\"id\":\"file-abc\"}"));
    BatchFile file = asyncClient.openai().files().get("file-abc").get(10, TimeUnit.SECONDS);
    assertEquals("file-abc", file.getId());
    assertEquals("/files/file-abc", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }
}
