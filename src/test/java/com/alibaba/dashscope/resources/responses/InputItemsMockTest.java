// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.responses;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.DashScopeAsyncClient;
import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.types.common.CursorListParams;
import com.alibaba.dashscope.types.responses.AsyncInputItemList;
import com.alibaba.dashscope.types.responses.InputItem;
import com.alibaba.dashscope.types.responses.InputItemList;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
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
class InputItemsMockTest {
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
  void listParsesPageWithParentMetadata() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setBody(
                "{\"object\":\"list\",\"id\":\"resp_1\",\"model\":\"qwen-plus\",\"created_at\":1760000000000,"
                    + "\"data\":[{\"id\":\"msg_1\",\"type\":\"message\",\"role\":\"user\","
                    + "\"content\":[{\"type\":\"input_text\",\"text\":\"hi\"}]}],"
                    + "\"first_id\":\"msg_1\",\"last_id\":\"msg_1\",\"has_more\":false}"));
    InputItemList page = client.responses().inputItems().list("resp_1");
    assertEquals("resp_1", page.getId());
    assertEquals("qwen-plus", page.getModel());
    assertEquals(Long.valueOf(1760000000000L), page.getCreatedAt()); // 毫秒
    assertEquals(1, page.getData().size());
    assertEquals("hi", page.getData().get(0).getContent().get(0).getText());
    assertFalse(page.hasNextPage());
    assertEquals(
        "/responses/resp_1/input_items", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void crossPagePrefersLastIdAndSendsRawCursor() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setBody(
                "{\"data\":[{\"id\":\"msg_1\"}],\"first_id\":\"msg_1\",\"last_id\":\"msg_1\",\"has_more\":true}"));
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setBody(
                "{\"data\":[{\"id\":\"msg_2\"}],\"first_id\":\"msg_2\",\"last_id\":\"msg_2\",\"has_more\":false}"));
    InputItemList first =
        client
            .responses()
            .inputItems()
            .list("resp_1", CursorListParams.builder().limit(1).order("asc").build());
    assertTrue(first.hasNextPage());
    InputItemList second = first.nextPage();
    assertEquals("msg_2", second.getData().get(0).getId());
    assertFalse(second.hasNextPage());
    assertThrows(IllegalStateException.class, second::nextPage);
    server.takeRequest(5, TimeUnit.SECONDS); // 第一页
    RecordedRequest req2 = server.takeRequest(5, TimeUnit.SECONDS);
    // after 游标原始值进 query，编码由传输层完成（此处无特殊字符，原样可见）
    assertTrue(req2.getPath().contains("after=msg_1"), req2.getPath());
    assertTrue(req2.getPath().contains("limit=1"));
    assertTrue(req2.getPath().contains("order=asc"));
  }

  @Test
  void iterPagesWalksLazily() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setBody("{\"data\":[{\"id\":\"msg_1\"}],\"last_id\":\"msg_1\",\"has_more\":true}"));
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setBody("{\"data\":[{\"id\":\"msg_2\"}],\"last_id\":\"msg_2\",\"has_more\":false}"));
    List<String> ids = new ArrayList<>();
    for (InputItemList page : client.responses().inputItems().list("resp_1").iterPages()) {
      for (InputItem item : page) {
        ids.add(item.getId());
      }
    }
    assertEquals(Arrays.asList("msg_1", "msg_2"), ids);
  }

  @Test
  void cursorFallsBackToLastElementId() throws Exception {
    // 无 last_id 时 cursor 取末元素 id（CursorPage 语义）
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setBody("{\"data\":[{\"id\":\"msg_9\"}],\"has_more\":true}"));
    server.enqueue(
        new MockResponse().setResponseCode(200).setBody("{\"data\":[],\"has_more\":false}"));
    InputItemList first = client.responses().inputItems().list("resp_1");
    assertEquals("msg_9", first.cursor());
    first.nextPage();
    assertTrue(server.takeRequest(5, TimeUnit.SECONDS) != null);
    assertTrue(server.takeRequest(5, TimeUnit.SECONDS).getPath().contains("after=msg_9"));
  }

  @Test
  void validationAndIdEncoding() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            client
                .responses()
                .inputItems()
                .list("resp_1", CursorListParams.builder().limit(0).build()));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            client
                .responses()
                .inputItems()
                .list("resp_1", CursorListParams.builder().order("up").build()));
    assertThrows(IllegalArgumentException.class, () -> client.responses().inputItems().list(null));
    assertEquals(0, server.getRequestCount());
  }

  @Test
  void innerPageCarriesEnvelopeSyncAndAsync() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setHeader("x-request-id", "req-p1")
            .setBody("{\"data\":[{\"id\":\"msg_1\"}],\"last_id\":\"msg_1\",\"has_more\":true}"));
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setHeader("x-request-id", "req-p2")
            .setBody("{\"data\":[],\"has_more\":false}"));
    InputItemList first = client.responses().inputItems().list("resp_1");
    assertEquals("req-p1", first.getPage().getRequestId());
    assertEquals("req-p2", first.nextPage().getPage().getRequestId());
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setHeader("x-request-id", "req-a1")
            .setBody("{\"data\":[],\"has_more\":false}"));
    try (DashScopeAsyncClient async = asyncClient(r -> r.run())) {
      AsyncInputItemList page =
          async.responses().inputItems().list("resp_1").get(5, TimeUnit.SECONDS);
      assertEquals("req-a1", page.getPage().getRequestId());
    }
  }

  /** The counting executor runs inline; every SDK-offloaded task must pass through it. */
  private DashScopeAsyncClient asyncClient(java.util.concurrent.Executor executor)
      throws IOException {
    return DashScopeAsyncClient.builder()
        .apiKey("test-key")
        .baseUrl(server.url("/").toString())
        .maxRetries(0)
        .executor(executor)
        .build();
  }

  @Test
  void asyncNextPageRunsOnClientExecutor() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setHeader("x-request-id", "req-a1")
            .setBody("{\"data\":[{\"id\":\"msg_1\"}],\"last_id\":\"msg_1\",\"has_more\":true}"));
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setHeader("x-request-id", "req-a2")
            .setBody("{\"data\":[],\"has_more\":false}"));
    AtomicInteger executions = new AtomicInteger();
    try (DashScopeAsyncClient async =
        asyncClient(
            command -> {
              executions.incrementAndGet();
              command.run();
            })) {
      AsyncInputItemList first =
          async.responses().inputItems().list("resp_1").get(5, TimeUnit.SECONDS);
      AsyncInputItemList second = first.nextPageAsync().get(5, TimeUnit.SECONDS);
      assertEquals("req-a2", second.getPage().getRequestId());
      assertFalse(second.isHasMore());
    }
    assertEquals(2, executions.get());
  }
}
