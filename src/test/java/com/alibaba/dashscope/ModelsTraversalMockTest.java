// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.types.models.Model;
import com.alibaba.dashscope.types.models.ModelList;
import com.alibaba.dashscope.types.models.ModelsListParams;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

/** Traversal surface (iter/listAll/isAvailable): lazy pages, defaults, probe guard. */
@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class ModelsTraversalMockTest {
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

  @Test
  void iterIsLazyAcrossPages() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"models\":[{\"model\":\"a\"},{\"model\":\"b\"}],"
                + "\"page_no\":1,\"page_size\":2,\"total\":3}}"));
    Iterator<Model> it =
        client
            .models()
            .iter(
                ModelsListParams.builder()
                    .pageSize(2)
                    .capabilities(Collections.singletonList("TG"))
                    .build());
    assertEquals("a", it.next().getModel());
    assertEquals(1, server.getRequestCount()); // page 2 not fetched yet
    server.enqueue(
        okJson(
            "{\"output\":{\"models\":[{\"model\":\"c\"}],"
                + "\"page_no\":2,\"page_size\":2,\"total\":3}}"));
    assertEquals("b", it.next().getModel());
    assertEquals("c", it.next().getModel());
    assertFalse(it.hasNext());
    assertEquals(2, server.getRequestCount());
    server.takeRequest(5, TimeUnit.SECONDS);
    RecordedRequest second = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/models?page_no=2&page_size=2&capabilities=TG", second.getPath()); // filters kept
  }

  @Test
  void iterDefaultsPageSize100() throws Exception {
    server.enqueue(okJson("{\"output\":{\"models\":[],\"total\":0}}"));
    client.models().iter(ModelsListParams.builder().build()).hasNext();
    assertEquals(
        "/models?page_no=1&page_size=100", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void listAllCollectsEveryPage() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"models\":[{\"model\":\"a\"}],"
                + "\"page_no\":1,\"page_size\":1,\"total\":2}}"));
    server.enqueue(
        okJson(
            "{\"output\":{\"models\":[{\"model\":\"b\"}],"
                + "\"page_no\":2,\"page_size\":1,\"total\":2}}"));
    List<Model> all = client.models().listAll(ModelsListParams.builder().pageSize(1).build());
    assertEquals(
        Arrays.asList("a", "b"), all.stream().map(Model::getModel).collect(Collectors.toList()));
  }

  @Test
  void bareArrayLargerThanRequestedPageIsTerminal() throws Exception {
    // A bare array is the whole catalog: no page 2 exists, even when it outgrows the requested
    // page size. Traversal must not fabricate pages or duplicate models.
    String bare = "{\"output\":[{\"model\":\"a\"},{\"model\":\"b\"},{\"model\":\"c\"}]}";
    server.enqueue(okJson(bare));
    ModelList page = client.models().list(1, 2);
    assertEquals(3, page.getModels().size());
    assertFalse(page.hasNextPage());
    assertNull(page.nextPage());
    server.enqueue(okJson(bare));
    List<Model> all = client.models().listAll(ModelsListParams.builder().pageSize(2).build());
    assertEquals(3, all.size());
    // One HTTP request total: no fabricated page 2, and the second identical query hits the
    // catalog cache.
    assertEquals(1, server.getRequestCount());
  }

  @Test
  void totalUnknownWalkContinuesOnFullPages() throws Exception {
    server.enqueue(
        okJson("{\"output\":{\"models\":[{\"model\":\"a\"},{\"model\":\"b\"}],\"page_size\":2}}"));
    server.enqueue(okJson("{\"output\":{\"models\":[{\"model\":\"c\"}],\"page_size\":2}}"));
    assertEquals(3, client.models().listAll(ModelsListParams.builder().pageSize(2).build()).size());
  }

  @Test
  void isAvailableTrueFalseAndBlank() throws Exception {
    server.enqueue(okJson("{\"output\":{\"models\":[{\"model\":\"qwen-plus\"}]}}"));
    assertTrue(client.models().isAvailable("qwen-plus"));
    server.enqueue(okJson("{\"output\":{\"models\":[]}}"));
    assertFalse(client.models().isAvailable("no-such"));
    assertThrows(IllegalArgumentException.class, () -> client.models().isAvailable(" "));
  }

  @Test
  void isAvailablePropagatesHttpErrorEvenWhenLenient() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(500)
            .setBody("{\"code\":\"InternalError\",\"message\":\"boom\"}"));
    try (DashScopeClient lenient =
        DashScopeClient.builder()
            .apiKey("k")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .raiseOnError(false)
            .build()) {
      assertThrows(
          com.alibaba.dashscope.errors.DashScopeException.class,
          () -> lenient.models().isAvailable("qwen-plus"));
    }
  }

  @Test
  void perCallWorkspaceOverrideInjected() throws Exception {
    server.enqueue(okJson("{\"output\":{\"models\":[{\"model\":\"m\"}],\"total\":1}}"));
    ModelList page =
        client
            .models()
            .list(
                ModelsListParams.builder().build(),
                RequestOptions.builder().workspace("ws-override").build());
    assertEquals("ws-override", page.getModels().get(0).getWorkspace());
  }
}
