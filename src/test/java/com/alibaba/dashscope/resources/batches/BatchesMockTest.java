// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.batches;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.errors.InternalServerException;
import com.alibaba.dashscope.shared.SdkInfo;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.batches.Batch;
import com.alibaba.dashscope.types.batches.BatchCreateParams;
import com.alibaba.dashscope.types.batches.BatchListParams;
import com.alibaba.dashscope.types.common.CursorPage;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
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
class BatchesMockTest {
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
            .maxRetries(2)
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

  private static BatchCreateParams createParams() {
    return BatchCreateParams.builder()
        .inputFileId("file-abc")
        .endpoint("/v1/chat/completions")
        .build();
  }

  @Test
  void createBodyShapeAndDefaultNoRetry() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(500)
            .setBody("{\"error\":{\"code\":\"InternalError\",\"message\":\"boom\"}}"));
    assertThrows(InternalServerException.class, () -> client.batches().create(createParams()));
    // client maxRetries=2, but create defaults to 0: exactly one attempt.
    assertEquals(1, server.getRequestCount());
  }

  @Test
  void createExplicitMaxRetriesHonored() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(500).setBody("{}"));
    server.enqueue(new MockResponse().setResponseCode(500).setBody("{}"));
    assertThrows(
        InternalServerException.class,
        () ->
            client
                .batches()
                .create(createParams(), RequestOptions.builder().maxRetries(1).build()));
    assertEquals(2, server.getRequestCount());
  }

  @Test
  void createSendsThreeFieldsPlusMetadata() throws Exception {
    server.enqueue(okJson("{\"id\":\"batch_1\",\"status\":\"validating\"}"));
    Batch batch =
        client
            .batches()
            .create(
                BatchCreateParams.builder()
                    .inputFileId("file-abc")
                    .endpoint("/v1/chat/completions")
                    .completionWindow("48h")
                    .metadata(Collections.singletonMap("job", "nightly"))
                    .build());
    assertEquals("batch_1", batch.getId());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("POST", request.getMethod());
    assertEquals("/batches", request.getPath());
    JsonNode body = JsonSupport.readTree(request.getBody().readUtf8());
    assertEquals("file-abc", body.get("input_file_id").asText());
    assertEquals("/v1/chat/completions", body.get("endpoint").asText());
    assertEquals("48h", body.get("completion_window").asText());
    assertEquals("nightly", body.get("metadata").get("job").asText());
  }

  @Test
  void createWithoutMetadataOmitsKey() throws Exception {
    server.enqueue(okJson("{\"id\":\"batch_1\"}"));
    client.batches().create(createParams());
    JsonNode body =
        JsonSupport.readTree(server.takeRequest(5, TimeUnit.SECONDS).getBody().readUtf8());
    assertFalse(body.has("metadata"));
    assertEquals("24h", body.get("completion_window").asText());
  }

  @Test
  void getUsesEncodedIdAndDefaultRetry() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(500).setBody("{}"));
    server.enqueue(okJson("{\"id\":\"batch/a?b\",\"status\":\"completed\"}"));
    Batch batch = client.batches().get("batch/a?b");
    assertEquals("completed", batch.getStatus());
    // client maxRetries=2 applies to get: the 500 was retried.
    assertEquals(2, server.getRequestCount());
    assertEquals("/batches/batch%2Fa%3Fb", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void sdkClientHeaderCarriesSingleGenerationMarker() throws Exception {
    server.enqueue(okJson("{\"id\":\"batch_1\",\"status\":\"completed\"}"));
    client.batches().get("batch_1");
    assertEquals(
        "java-sdk/" + SdkInfo.VERSION + "/batches3",
        server.takeRequest(5, TimeUnit.SECONDS).getHeader("x-dashscope-sdk-client"));
  }

  @Test
  void listSendsCsvFiltersAndPaginatesByLastId() throws Exception {
    server.enqueue(
        okJson(
            "{\"object\":\"list\",\"data\":[{\"id\":\"b1\"},{\"id\":\"b2\"}],"
                + "\"first_id\":\"b1\",\"last_id\":\"b2\",\"has_more\":true}"));
    server.enqueue(
        okJson(
            "{\"object\":\"list\",\"data\":[{\"id\":\"b3\"}],"
                + "\"first_id\":\"b3\",\"last_id\":\"b3\",\"has_more\":false}"));
    CursorPage<Batch> page =
        client
            .batches()
            .list(
                BatchListParams.builder()
                    .inputFileIds(Arrays.asList("file-1", "file-2"))
                    .status(Arrays.asList("completed", "failed"))
                    .dsName("qwen-plus")
                    .limit(2)
                    .build());
    assertEquals("b2", page.getLastId());
    assertEquals("b1", page.getFirstId());
    CursorPage<Batch> next = page.nextPage();
    assertFalse(next.hasNextPage());
    RecordedRequest first = server.takeRequest(5, TimeUnit.SECONDS);
    assertTrue(
        first.getPath().contains("input_file_ids=file-1%2Cfile-2")
            || first.getPath().contains("input_file_ids=file-1,file-2"));
    assertTrue(first.getPath().contains("ds_name=qwen-plus"));
    assertTrue(first.getPath().contains("limit=2"));
    RecordedRequest second = server.takeRequest(5, TimeUnit.SECONDS);
    assertTrue(second.getPath().contains("after=b2"));
  }

  @Test
  void listOmitsLimitWhenUnsetSoServerDefaultApplies() throws Exception {
    server.enqueue(okJson("{\"object\":\"list\",\"data\":[],\"has_more\":false}"));
    client.batches().list(BatchListParams.builder().build());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertFalse(request.getPath().contains("limit="), request.getPath());
  }

  @Test
  void cancelIsPostWithoutBody() throws Exception {
    server.enqueue(okJson("{\"id\":\"batch_1\",\"status\":\"cancelling\"}"));
    Batch batch = client.batches().cancel("batch_1");
    assertEquals("cancelling", batch.getStatus());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("POST", request.getMethod());
    assertEquals("/batches/batch_1/cancel", request.getPath());
    assertEquals(0, request.getBodySize());
  }

  @Test
  void blankBatchIdRejectedLocally() {
    assertThrows(IllegalArgumentException.class, () -> client.batches().get(""));
    assertThrows(IllegalArgumentException.class, () -> client.batches().cancel(null));
    assertEquals(0, server.getRequestCount());
  }

  @Test
  void relativePathIdsRejectedBeforeIo() {
    for (int i = 0; i < 6; i++) {
      server.enqueue(okJson("{\"id\":\"batch-1\",\"status\":\"completed\"}"));
    }

    assertThrows(IllegalArgumentException.class, () -> client.batches().get("."));
    assertThrows(IllegalArgumentException.class, () -> client.batches().get(".."));
    assertThrows(IllegalArgumentException.class, () -> client.batches().cancel("."));
    assertThrows(IllegalArgumentException.class, () -> client.batches().cancel(".."));
    assertThrows(IllegalArgumentException.class, () -> client.batches().wait("."));
    assertThrows(IllegalArgumentException.class, () -> client.batches().wait(".."));

    assertEquals(0, server.getRequestCount());
  }
}
