// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.batches;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.types.batches.FileContent;
import java.io.IOException;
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
class BatchesDownloadMockTest {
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

  private static MockResponse okJson(String json) {
    return new MockResponse().setResponseCode(200).setBody(json);
  }

  @Test
  void downloadOutputByIdFetchesThenDownloads() throws Exception {
    server.enqueue(
        okJson("{\"id\":\"batch_1\",\"status\":\"completed\",\"output_file_id\":\"file-out\"}"));
    server.enqueue(new MockResponse().setResponseCode(200).setBody("{\"result\":1}\n"));
    FileContent content = client.batches().downloadOutput("batch_1");
    assertEquals("{\"result\":1}\n", content.text());
    assertEquals("/batches/batch_1", server.takeRequest(5, TimeUnit.SECONDS).getPath());
    assertEquals("/files/file-out/content", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void unfinishedBatchReturnsNullWithoutContentRequest() throws Exception {
    server.enqueue(okJson("{\"id\":\"batch_1\",\"status\":\"in_progress\"}"));
    assertNull(client.batches().downloadOutput("batch_1"));
    assertEquals(1, server.getRequestCount());
  }

  @Test
  void blankErrorFileIdReturnsNull() throws Exception {
    server.enqueue(
        okJson("{\"id\":\"batch_1\",\"status\":\"completed\",\"error_file_id\":\"  \"}"));
    assertNull(client.batches().downloadError("batch_1"));
    assertEquals(1, server.getRequestCount());
  }

  @Test
  void downloadErrorFromBatchObjectSkipsGet() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody("{\"error_line\":1}\n"));
    com.alibaba.dashscope.types.batches.Batch batch =
        com.alibaba.dashscope.transport.JsonSupport.mapper()
            .convertValue(
                com.alibaba.dashscope.transport.JsonSupport.readTree(
                    "{\"id\":\"batch_1\",\"status\":\"completed\",\"error_file_id\":\"file-err\"}"),
                com.alibaba.dashscope.types.batches.Batch.class);
    FileContent content = client.batches().downloadError(batch);
    assertEquals("{\"error_line\":1}\n", content.text());
    assertEquals(1, server.getRequestCount());
    assertEquals("/files/file-err/content", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }
}
