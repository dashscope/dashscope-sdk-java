// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.batches;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.errors.ApiStatusException;
import com.alibaba.dashscope.shared.SdkInfo;
import com.alibaba.dashscope.types.batches.BatchFile;
import com.alibaba.dashscope.types.batches.BatchFile.FileDeletion;
import com.alibaba.dashscope.types.batches.BatchFileListParams;
import com.alibaba.dashscope.types.batches.BatchFileUploadParams;
import com.alibaba.dashscope.types.batches.FileContent;
import com.alibaba.dashscope.types.common.CursorPage;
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
import org.junit.jupiter.api.io.TempDir;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class BatchFilesMockTest {
  @TempDir Path tempDir;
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
    return new MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody(json);
  }

  private Path jsonlFile(String content) throws IOException {
    Path file = tempDir.resolve("input.jsonl");
    Files.write(file, content.getBytes(StandardCharsets.UTF_8));
    return file;
  }

  @Test
  void uploadUsesSingularFileFieldAndPurpose() throws Exception {
    Path file = jsonlFile("{\"custom_id\":\"1\"}\n");
    server.enqueue(
        okJson("{\"id\":\"file-abc\",\"object\":\"file\",\"bytes\":18,\"purpose\":\"batch\"}"));
    BatchFile result =
        client.batches().files().upload(BatchFileUploadParams.builder().filePath(file).build());
    assertEquals("file-abc", result.fileId());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("POST", request.getMethod());
    assertEquals("/files", request.getPath());
    String body = request.getBody().readUtf8();
    assertTrue(body.contains("name=\"purpose\""));
    assertTrue(body.contains("batch"));
    assertTrue(body.contains("name=\"file\""));
    assertFalse(body.contains("name=\"files\""));
    assertTrue(body.contains("filename=\"input.jsonl\""));
  }

  @Test
  void nativeBaseUrlDerivesCompatibleModeRoot() throws Exception {
    server.enqueue(okJson("{\"id\":\"file-abc\"}"));
    try (DashScopeClient nativeClient =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/api/v1").toString())
            .maxRetries(0)
            .build()) {
      nativeClient.batches().files().get("file-abc");
    }
    assertEquals(
        "/compatible-mode/v1/files/file-abc", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void sdkClientHeaderCarriesSingleGenerationMarker() throws Exception {
    server.enqueue(okJson("{\"id\":\"file-abc\"}"));
    client.batches().files().get("file-abc");
    assertEquals(
        "java-sdk/" + SdkInfo.VERSION + "/batches3",
        server.takeRequest(5, TimeUnit.SECONDS).getHeader("x-dashscope-sdk-client"));
  }

  @Test
  void uploadRejectsInvalidJsonlForBatchPurpose() throws Exception {
    Path file = jsonlFile("{\"ok\":1}\nnot-json\n");
    IllegalArgumentException e =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                client
                    .batches()
                    .files()
                    .upload(BatchFileUploadParams.builder().filePath(file).build()));
    assertTrue(e.getMessage().contains("2"));
    assertEquals(0, server.getRequestCount());
  }

  @Test
  void uploadRejectsAllBlankFile() throws Exception {
    Path file = jsonlFile("  \n\n");
    assertThrows(
        IllegalArgumentException.class,
        () ->
            client
                .batches()
                .files()
                .upload(BatchFileUploadParams.builder().filePath(file).build()));
  }

  @Test
  void fileExtractPurposeSkipsJsonlValidation() throws Exception {
    Path file = jsonlFile("plain text, not json\n");
    server.enqueue(okJson("{\"id\":\"file-x\",\"purpose\":\"file-extract\"}"));
    BatchFile result =
        client
            .batches()
            .files()
            .upload(BatchFileUploadParams.builder().filePath(file).purpose("file-extract").build());
    assertEquals("file-x", result.getId());
  }

  @Test
  void listSendsQueryAndPaginatesByCursor() throws Exception {
    server.enqueue(
        okJson(
            "{\"object\":\"list\",\"data\":[{\"id\":\"f1\"},{\"id\":\"f2\"}],\"has_more\":true}"));
    server.enqueue(okJson("{\"object\":\"list\",\"data\":[{\"id\":\"f3\"}],\"has_more\":false}"));
    CursorPage<BatchFile> page =
        client
            .batches()
            .files()
            .list(BatchFileListParams.builder().purpose("batch").limit(2).build());
    assertEquals(2, page.getData().size());
    assertTrue(page.hasNextPage());
    CursorPage<BatchFile> next = page.nextPage();
    assertEquals("f3", next.getData().get(0).getId());
    assertFalse(next.hasNextPage());
    RecordedRequest first = server.takeRequest(5, TimeUnit.SECONDS);
    assertTrue(first.getPath().startsWith("/files?"));
    assertTrue(first.getPath().contains("purpose=batch"));
    assertTrue(first.getPath().contains("limit=2"));
    RecordedRequest second = server.takeRequest(5, TimeUnit.SECONDS);
    assertTrue(second.getPath().contains("after=f2"));
  }

  @Test
  void specialCharIdEncodedExactlyOnceInPath() throws Exception {
    server.enqueue(okJson("{\"id\":\"file/a?b\"}"));
    client.batches().files().get("file/a?b");
    assertEquals("/files/file%2Fa%3Fb", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void specialCharCursorNotDoubleEncoded() throws Exception {
    server.enqueue(okJson("{\"object\":\"list\",\"data\":[{\"id\":\"f/a?b\"}],\"has_more\":true}"));
    server.enqueue(okJson("{\"object\":\"list\",\"data\":[],\"has_more\":false}"));
    CursorPage<BatchFile> page = client.batches().files().list(null);
    page.nextPage();
    server.takeRequest(5, TimeUnit.SECONDS);
    RecordedRequest second = server.takeRequest(5, TimeUnit.SECONDS);
    // OkHttp encodes the query component exactly once: '/' → %2F, '?' → %3F, no %252F/%253F.
    assertTrue(second.getPath().contains("after=f%2Fa%3Fb"));
    assertFalse(second.getPath().contains("%252F"));
    assertFalse(second.getPath().contains("%253F"));
  }

  @Test
  void contentReturnsRawBytes() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody("{\"a\":1}\n{\"a\":2}\n"));
    FileContent content = client.batches().files().content("file-abc");
    assertEquals("{\"a\":1}\n{\"a\":2}\n", content.text());
    assertFalse(content.isError());
    assertEquals("/files/file-abc/content", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void contentRaisesOnRedirectInsteadOfReturningBody() throws Exception {
    // Redirects are disabled on purpose: an un-followed 302 must never masquerade as a file body.
    server.enqueue(
        new MockResponse()
            .setResponseCode(302)
            .setHeader("Location", "https://elsewhere.example/files/file-abc")
            .setBody("<html>moved</html>"));
    ApiStatusException e =
        assertThrows(ApiStatusException.class, () -> client.batches().files().content("file-abc"));
    assertEquals(302, e.getStatusCode());
    assertEquals("HTTP_302", e.getCode());
  }

  @Test
  void lenientContentMarksRedirectAsError() throws Exception {
    try (DashScopeClient lenient =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .raiseOnError(false)
            .build()) {
      server.enqueue(
          new MockResponse()
              .setResponseCode(302)
              .setHeader("Location", "https://elsewhere.example/files/file-abc")
              .setBody("<html>moved</html>"));
      FileContent content = lenient.batches().files().content("file-abc");
      assertTrue(content.isError());
      assertEquals(302, content.getStatusCode());
      assertEquals("HTTP_302", content.getCode());
    }
  }

  @Test
  void deleteMapsReceipt() throws Exception {
    server.enqueue(okJson("{\"id\":\"file-abc\",\"object\":\"file\",\"deleted\":true}"));
    FileDeletion deletion = client.batches().files().delete("file-abc");
    assertTrue(deletion.getDeleted());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("DELETE", request.getMethod());
    assertEquals("/files/file-abc", request.getPath());
  }

  @Test
  void blankIdRejectedLocally() {
    assertThrows(IllegalArgumentException.class, () -> client.batches().files().get(" "));
    assertThrows(IllegalArgumentException.class, () -> client.batches().files().content(null));
    assertThrows(IllegalArgumentException.class, () -> client.batches().files().delete(""));
    assertEquals(0, server.getRequestCount());
  }

  @Test
  void relativePathIdsRejectedBeforeIo() {
    for (int i = 0; i < 6; i++) {
      server.enqueue(okJson("{\"id\":\"file-1\",\"deleted\":true}"));
    }

    assertThrows(IllegalArgumentException.class, () -> client.batches().files().content("."));
    assertThrows(IllegalArgumentException.class, () -> client.batches().files().content(".."));
    assertThrows(IllegalArgumentException.class, () -> client.batches().files().get("."));
    assertThrows(IllegalArgumentException.class, () -> client.batches().files().get(".."));
    assertThrows(IllegalArgumentException.class, () -> client.batches().files().delete("."));
    assertThrows(IllegalArgumentException.class, () -> client.batches().files().delete(".."));

    assertEquals(0, server.getRequestCount());
  }
}
