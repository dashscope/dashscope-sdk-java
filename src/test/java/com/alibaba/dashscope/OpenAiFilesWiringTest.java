// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.types.batches.BatchFile;
import com.alibaba.dashscope.types.batches.BatchFileUploadParams;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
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
class OpenAiFilesWiringTest {
  private static final String FILE_JSON =
      "{\"id\":\"file-b1\",\"object\":\"file\",\"bytes\":3,\"created_at\":1700000000,"
          + "\"filename\":\"dry.jsonl\",\"purpose\":\"batch\"}";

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

  @Test
  void openaiFilesUploadHitsCompatibleFilesEndpoint() throws Exception {
    Path jsonl = Files.createTempFile("openai-files-wiring", ".jsonl");
    Files.write(jsonl, "{}\n".getBytes(StandardCharsets.UTF_8));
    try {
      server.enqueue(new MockResponse().setResponseCode(200).setBody(FILE_JSON));
      BatchFile file =
          client
              .openai()
              .files()
              .upload(BatchFileUploadParams.builder().filePath(jsonl).purpose("batch").build());
      assertEquals("file-b1", file.getId());
      RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
      assertEquals("POST", request.getMethod());
      assertEquals("/files", request.getPath());
      String multipart = request.getBody().readUtf8();
      assertTrue(multipart.contains("name=\"file\""));
      assertTrue(multipart.contains("batch"));
    } finally {
      Files.deleteIfExists(jsonl);
    }
  }

  @Test
  void openaiFilesGetMatchesBatchesFilesContract() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody(FILE_JSON));
    server.enqueue(new MockResponse().setResponseCode(200).setBody(FILE_JSON));
    BatchFile viaOpenai = client.openai().files().get("file-b1");
    BatchFile viaBatches = client.batches().files().get("file-b1");
    assertEquals(viaBatches.getId(), viaOpenai.getId());
    assertEquals("/files/file-b1", server.takeRequest(5, TimeUnit.SECONDS).getPath());
    assertEquals("/files/file-b1", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }
}
