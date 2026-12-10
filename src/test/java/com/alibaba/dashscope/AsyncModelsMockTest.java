// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.types.models.Model;
import com.alibaba.dashscope.types.models.ModelList;
import com.alibaba.dashscope.types.models.ModelsListParams;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

/** Async models surface: listAll/isAvailable futures, async-bound pages, Flowable iter. */
@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class AsyncModelsMockTest {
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
    return new MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody(json);
  }

  @Test
  void asyncListAllAndIsAvailable() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"models\":[{\"model\":\"a\"}],"
                + "\"page_no\":1,\"page_size\":100,\"total\":1}}"));
    assertEquals(
        1,
        client
            .models()
            .listAll(ModelsListParams.builder().build())
            .get(5, TimeUnit.SECONDS)
            .size());
    server.enqueue(okJson("{\"output\":{\"models\":[{\"model\":\"a\"}]}}"));
    assertTrue(client.models().isAvailable("a").get(5, TimeUnit.SECONDS));
  }

  @Test
  void asyncPageBindsAsyncTraversal() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"models\":[{\"model\":\"a\"}],"
                + "\"page_no\":1,\"page_size\":1,\"total\":2}}"));
    ModelList page =
        client
            .models()
            .list(ModelsListParams.builder().pageSize(1).build())
            .get(5, TimeUnit.SECONDS);
    assertThrows(IllegalStateException.class, page::nextPage);
    server.enqueue(
        okJson(
            "{\"output\":{\"models\":[{\"model\":\"b\"}],"
                + "\"page_no\":2,\"page_size\":1,\"total\":2}}"));
    assertEquals("b", page.nextPageAsync().get(5, TimeUnit.SECONDS).getModels().get(0).getModel());
  }

  @Test
  void asyncLegacyListBindsAsyncTraversal() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"models\":[{\"model\":\"a\"}],"
                + "\"page_no\":1,\"page_size\":1,\"total\":2}}"));
    ModelList page = client.models().list(1, 1).get(5, TimeUnit.SECONDS);
    assertThrows(IllegalStateException.class, page::nextPage);
    server.enqueue(
        okJson(
            "{\"output\":{\"models\":[{\"model\":\"b\"}],"
                + "\"page_no\":2,\"page_size\":1,\"total\":2}}"));
    assertEquals("b", page.nextPageAsync().get(5, TimeUnit.SECONDS).getModels().get(0).getModel());
  }

  @Test
  void asyncNullOptionsTolerated() throws Exception {
    // The async surface delegates to the sync service; null options must not NPE there.
    server.enqueue(okJson("{\"output\":{\"models\":[{\"model\":\"a\"}]}}"));
    assertEquals("a", client.models().get("a", null).get(5, TimeUnit.SECONDS).getModel());
  }

  @Test
  void asyncNullParamsTolerated() throws Exception {
    // Null params must normalize like the sync service, and any failure must surface through
    // the future, not as a synchronous throw at call time.
    server.enqueue(okJson("{\"output\":{\"models\":[{\"model\":\"a\"}]}}"));
    assertEquals(
        "a", client.models().list(null).get(5, TimeUnit.SECONDS).getModels().get(0).getModel());
  }

  @Test
  void asyncIterStreamsAllPages() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"models\":[{\"model\":\"a\"}],"
                + "\"page_no\":1,\"page_size\":1,\"total\":2}}"));
    server.enqueue(
        okJson(
            "{\"output\":{\"models\":[{\"model\":\"b\"}],"
                + "\"page_no\":2,\"page_size\":1,\"total\":2}}"));
    List<String> ids =
        client
            .models()
            .iter(ModelsListParams.builder().pageSize(1).build())
            .map(Model::getModel)
            .toList()
            .blockingGet();
    assertEquals(Arrays.asList("a", "b"), ids);
  }
}
