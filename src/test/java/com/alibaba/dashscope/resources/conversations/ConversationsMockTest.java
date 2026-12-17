// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.conversations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.DashScopeAsyncClient;
import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.errors.BadRequestException;
import com.alibaba.dashscope.shared.SdkInfo;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.common.CursorListParams;
import com.alibaba.dashscope.types.conversations.AsyncConversationItemList;
import com.alibaba.dashscope.types.conversations.Conversation;
import com.alibaba.dashscope.types.conversations.ConversationCreateParams;
import com.alibaba.dashscope.types.conversations.ConversationDeleted;
import com.alibaba.dashscope.types.conversations.ConversationItem;
import com.alibaba.dashscope.types.conversations.ConversationItemDeleted;
import com.alibaba.dashscope.types.conversations.ConversationItemList;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executor;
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
class ConversationsMockTest {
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
  void createSendsMetadataAndItems() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setBody(
                "{\"id\":\"conv_1\",\"object\":\"conversation\",\"created_at\":1760000000000}"));
    Map<String, Object> item = new LinkedHashMap<>();
    item.put("type", "message");
    item.put("role", "user");
    item.put("content", "hi");
    Conversation c =
        client
            .conversations()
            .create(
                ConversationCreateParams.builder()
                    .metadata(Collections.singletonMap("topic", "billing"))
                    .items(Arrays.asList(item))
                    .build());
    assertEquals("conv_1", c.getId());
    RecordedRequest req = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/conversations", req.getPath());
    JsonNode body = JsonSupport.readTree(req.getBody().readUtf8());
    assertEquals("billing", body.path("metadata").path("topic").asText());
    assertEquals("hi", body.path("items").get(0).path("content").asText());
  }

  @Test
  void emptyCreateSendsEmptyObject() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody("{\"id\":\"conv_1\"}"));
    client.conversations().create(ConversationCreateParams.builder().build());
    assertEquals("{}", server.takeRequest(5, TimeUnit.SECONDS).getBody().readUtf8());
  }

  @Test
  void updateRequiresMetadataAndFullyReplaces() throws Exception {
    assertThrows(
        IllegalArgumentException.class, () -> client.conversations().update("conv_1", null));
    assertEquals(0, server.getRequestCount());
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setBody("{\"id\":\"conv_1\",\"metadata\":{\"topic\":\"new\"}}"));
    Conversation c =
        client.conversations().update("conv_1", Collections.singletonMap("topic", "new"));
    assertEquals("new", c.getMetadata().get("topic"));
    RecordedRequest req = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("POST", req.getMethod()); // update 走 POST（线上契约表）
    assertEquals("/conversations/conv_1", req.getPath());
    assertEquals("{\"metadata\":{\"topic\":\"new\"}}", req.getBody().readUtf8());
  }

  @Test
  void getDeleteEncodeIds() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody("{\"id\":\"conv/1\"}"));
    client.conversations().get("conv/1");
    assertEquals("/conversations/conv%2F1", server.takeRequest(5, TimeUnit.SECONDS).getPath());
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setBody("{\"id\":\"conv_1\",\"deleted\":true,\"object\":\"conversation.deleted\"}"));
    ConversationDeleted d = client.conversations().delete("conv_1");
    assertTrue(d.isDeleted());
    assertEquals("conversation.deleted", d.getObject());
  }

  @Test
  void relativeDeleteIdsRejectedBeforeIo() {
    server.enqueue(
        new MockResponse().setResponseCode(200).setBody("{\"id\":\"conv_1\",\"deleted\":true}"));
    server.enqueue(
        new MockResponse().setResponseCode(200).setBody("{\"id\":\"conv_1\",\"deleted\":true}"));

    assertThrows(IllegalArgumentException.class, () -> client.conversations().delete("."));
    assertThrows(IllegalArgumentException.class, () -> client.conversations().delete(".."));

    assertEquals(0, server.getRequestCount());
  }

  @Test
  void sdkClientHeaderCarriesSingleGenerationMarker() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody("{\"id\":\"conv_1\"}"));
    client.conversations().get("conv_1");
    assertEquals(
        "java-sdk/" + SdkInfo.VERSION + "/conversations3",
        server.takeRequest(5, TimeUnit.SECONDS).getHeader("x-dashscope-sdk-client"));
  }

  @Test
  void itemsCreateDefaultsObjectToList() throws Exception {
    // items.create 响应缺 object → 补 "list"
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setBody(
                "{\"data\":[{\"id\":\"msg_1\",\"role\":\"user\",\"content\":\"hi\"}],\"has_more\":false}"));
    ConversationItemList page =
        client
            .conversations()
            .items()
            .create("conv_1", Arrays.asList(Collections.singletonMap("type", "message")));
    assertEquals("list", page.getObject());
    assertEquals("msg_1", page.getData().get(0).getId());
    RecordedRequest req = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/conversations/conv_1/items", req.getPath());
    assertTrue(JsonSupport.readTree(req.getBody().readUtf8()).path("items").isArray());
  }

  @Test
  void itemsListCrossPageAndItemsGetDelete() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setBody(
                "{\"object\":\"list\",\"data\":[{\"id\":\"msg_1\"}],\"last_id\":\"msg_1\",\"has_more\":true}"));
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setBody(
                "{\"object\":\"list\",\"data\":[{\"id\":\"msg_2\"}],\"last_id\":\"msg_2\",\"has_more\":false}"));
    ConversationItemList first =
        client.conversations().items().list("conv_1", CursorListParams.builder().limit(1).build());
    ConversationItemList second = first.nextPage();
    assertEquals("msg_2", second.getData().get(0).getId());
    server.takeRequest(5, TimeUnit.SECONDS);
    assertTrue(server.takeRequest(5, TimeUnit.SECONDS).getPath().contains("after=msg_1"));

    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setBody("{\"id\":\"msg_1\",\"role\":\"user\",\"content\":\"hi\"}"));
    ConversationItem item = client.conversations().items().get("conv_1", "msg/1");
    assertEquals("hi", item.text());
    assertEquals(
        "/conversations/conv_1/items/msg%2F1", server.takeRequest(5, TimeUnit.SECONDS).getPath());

    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setBody(
                "{\"id\":\"msg_1\",\"deleted\":true,\"object\":\"conversation.item.deleted\"}"));
    ConversationItemDeleted deleted = client.conversations().items().delete("conv_1", "msg_1");
    assertTrue(deleted.isDeleted());
    assertEquals("DELETE", server.takeRequest(5, TimeUnit.SECONDS).getMethod());
  }

  @Test
  void itemsValidationBeforeRoundTrip() {
    assertThrows(
        IllegalArgumentException.class,
        () -> client.conversations().items().create("conv_1", null));
    assertThrows(
        IllegalArgumentException.class,
        () -> client.conversations().items().create("conv_1", Collections.emptyList()));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            client
                .conversations()
                .items()
                .list("conv_1", CursorListParams.builder().limit(101).build()));
    assertEquals(0, server.getRequestCount());
  }

  @Test
  void nestedErrorBothRaiseStates() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(400)
            .setBody("{\"error\":{\"code\":\"InvalidParameter\",\"message\":\"bad\"}}"));
    assertThrows(BadRequestException.class, () -> client.conversations().get("conv_1"));
    try (DashScopeClient lax =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .raiseOnError(false)
            .build()) {
      server.enqueue(
          new MockResponse()
              .setResponseCode(200)
              .setBody("{\"error\":{\"code\":\"InvalidParameter\",\"message\":\"bad\"}}"));
      Conversation c = lax.conversations().get("conv_1");
      assertTrue(c.isError());
      assertEquals("InvalidParameter", c.getCode());
    }
  }

  @Test
  void innerPageCarriesEnvelopeSyncAndAsync() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setHeader("x-request-id", "req-p1")
            .setBody("{\"data\":[{\"id\":\"item_1\"}],\"last_id\":\"item_1\",\"has_more\":true}"));
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setHeader("x-request-id", "req-p2")
            .setBody("{\"data\":[],\"has_more\":false}"));
    ConversationItemList first = client.conversations().items().list("conv_1");
    assertEquals("req-p1", first.getPage().getRequestId());
    assertEquals("req-p2", first.nextPage().getPage().getRequestId());
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setHeader("x-request-id", "req-a1")
            .setBody("{\"data\":[],\"has_more\":false}"));
    try (DashScopeAsyncClient async = asyncClient(command -> command.run())) {
      AsyncConversationItemList page =
          async.conversations().items().list("conv_1").get(5, TimeUnit.SECONDS);
      assertEquals("req-a1", page.getPage().getRequestId());
    }
  }

  @Test
  void asyncCreateAndUpdate() throws Exception {
    try (DashScopeAsyncClient async =
        DashScopeAsyncClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .build()) {
      server.enqueue(
          new MockResponse()
              .setResponseCode(200)
              .setBody(
                  "{\"id\":\"conv_1\",\"object\":\"conversation\",\"created_at\":1760000000000,"
                      + "\"metadata\":{\"topic\":\"a\"}}"));
      Conversation created =
          async
              .conversations()
              .create(
                  ConversationCreateParams.builder()
                      .metadata(Collections.singletonMap("topic", "a"))
                      .build())
              .get(5, TimeUnit.SECONDS);
      assertEquals("conv_1", created.getId());
      server.enqueue(
          new MockResponse()
              .setResponseCode(200)
              .setBody(
                  "{\"id\":\"conv_1\",\"object\":\"conversation\",\"metadata\":{\"topic\":\"b\"}}"));
      Conversation updated =
          async
              .conversations()
              .update("conv_1", Collections.singletonMap("topic", "b"))
              .get(5, TimeUnit.SECONDS);
      assertEquals("b", updated.getMetadata().get("topic"));
    }
  }

  @Test
  void asyncItemsCreateAndList() throws Exception {
    try (DashScopeAsyncClient async =
        DashScopeAsyncClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .build()) {
      String listBody =
          "{\"object\":\"list\",\"data\":[{\"id\":\"item_1\",\"type\":\"message\","
              + "\"role\":\"user\",\"content\":\"hi\"}],\"first_id\":\"item_1\",\"last_id\":\"item_1\","
              + "\"has_more\":false}";
      server.enqueue(new MockResponse().setResponseCode(200).setBody(listBody));
      Map<String, Object> item = new LinkedHashMap<>();
      item.put("role", "user");
      item.put("content", "hi");
      AsyncConversationItemList created =
          async
              .conversations()
              .items()
              .create("conv_1", Collections.singletonList(item))
              .get(5, TimeUnit.SECONDS);
      assertEquals("hi", created.getData().get(0).text());
      server.enqueue(new MockResponse().setResponseCode(200).setBody(listBody));
      AsyncConversationItemList listed =
          async.conversations().items().list("conv_1").get(5, TimeUnit.SECONDS);
      assertEquals(1, listed.getData().size());
      assertFalse(listed.hasNextPage());
    }
  }

  private DashScopeAsyncClient asyncClient(Executor executor) throws IOException {
    return DashScopeAsyncClient.builder()
        .apiKey("test-key")
        .baseUrl(server.url("/").toString())
        .maxRetries(0)
        .executor(executor)
        .build();
  }

  /** The counting executor runs inline; every SDK-offloaded task must pass through it. */
  private static Executor countingExecutor(AtomicInteger executions) {
    return command -> {
      executions.incrementAndGet();
      command.run();
    };
  }

  private static final String ITEMS_PAGE_1 =
      "{\"object\":\"list\",\"data\":[{\"id\":\"item_1\",\"type\":\"message\","
          + "\"role\":\"user\",\"content\":\"hi\"}],\"last_id\":\"item_1\",\"has_more\":true}";
  private static final String ITEMS_PAGE_2 = "{\"object\":\"list\",\"data\":[],\"has_more\":false}";

  @Test
  void asyncItemsListNextPageRunsOnClientExecutor() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody(ITEMS_PAGE_1));
    server.enqueue(new MockResponse().setResponseCode(200).setBody(ITEMS_PAGE_2));
    AtomicInteger executions = new AtomicInteger();
    try (DashScopeAsyncClient async = asyncClient(countingExecutor(executions))) {
      AsyncConversationItemList first =
          async.conversations().items().list("conv_1").get(5, TimeUnit.SECONDS);
      AsyncConversationItemList second = first.nextPageAsync().get(5, TimeUnit.SECONDS);
      assertFalse(second.isHasMore());
    }
    assertEquals(2, executions.get());
    server.takeRequest(5, TimeUnit.SECONDS);
    assertTrue(server.takeRequest(5, TimeUnit.SECONDS).getPath().contains("after=item_1"));
  }

  @Test
  void asyncItemsCreateNextPageRunsOnClientExecutor() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody(ITEMS_PAGE_1));
    server.enqueue(new MockResponse().setResponseCode(200).setBody(ITEMS_PAGE_2));
    AtomicInteger executions = new AtomicInteger();
    Map<String, Object> item = new LinkedHashMap<>();
    item.put("role", "user");
    try (DashScopeAsyncClient async = asyncClient(countingExecutor(executions))) {
      AsyncConversationItemList created =
          async
              .conversations()
              .items()
              .create("conv_1", Collections.singletonList(item))
              .get(5, TimeUnit.SECONDS);
      assertFalse(created.nextPageAsync().get(5, TimeUnit.SECONDS).isHasMore());
    }
    assertEquals(2, executions.get());
  }
}
