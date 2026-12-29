// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.responses;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.DashScopeAsyncClient;
import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.errors.AuthenticationException;
import com.alibaba.dashscope.shared.SdkInfo;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.responses.AsyncInputItemList;
import com.alibaba.dashscope.types.responses.ResponseCreateParams;
import com.alibaba.dashscope.types.responses.ResponseDeleted;
import com.alibaba.dashscope.types.responses.ResponseStreamEvent;
import com.alibaba.dashscope.types.responses.StoredResponse;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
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
class ResponsesMockTest {
  private static final String DELTA_FRAMES =
      "data:"
          + " {\"type\":\"response.created\",\"sequence_number\":0,\"response\":{\"id\":\"resp_1\",\"status\":\"in_progress\"}}\n\n"
          + "data:"
          + " {\"type\":\"response.output_text.delta\",\"sequence_number\":1,\"delta\":\"你好\"}\n\n"
          + "data:"
          + " {\"type\":\"response.reasoning_text.delta\",\"sequence_number\":2,\"delta\":\"思考\"}\n\n"
          + "data:"
          + " {\"type\":\"response.output_text.delta\",\"sequence_number\":3,\"delta\":\"世界\"}\n\n";
  private static final String COMPLETED =
      "data:"
          + " {\"type\":\"response.completed\",\"sequence_number\":4,\"response\":{\"id\":\"resp_1\",\"status\":\"completed\",\"output\":[{\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":\"你好世界\"}]}],\"usage\":{\"input_tokens\":3,\"output_tokens\":5,\"total_tokens\":8}}}\n\n";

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

  private static ResponseCreateParams params() {
    return ResponseCreateParams.builder().model("qwen-plus").input("hi").build();
  }

  @Test
  void createSendsFlatBodyWithSessionHeader() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/json")
            .setBody(
                "{\"id\":\"resp_1\",\"object\":\"response\",\"status\":\"completed\","
                    + "\"output\":[{\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":\"你好\"}]}]}"));
    StoredResponse r =
        client
            .responses()
            .create(
                ResponseCreateParams.builder()
                    .model("qwen-plus")
                    .input("hi")
                    .sessionCache(true)
                    .build());
    assertEquals("你好", r.outputText());
    RecordedRequest req = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/responses", req.getPath());
    assertEquals("enable", req.getHeader("x-dashscope-session-cache"));
    JsonNode body = JsonSupport.readTree(req.getBody().readUtf8());
    assertEquals(false, body.path("stream").asBoolean());
    assertEquals("hi", body.path("input").asText());
  }

  @Test
  void getEncodesIdExactlyOnce() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody("{\"id\":\"resp/1?x#y\"}"));
    client.responses().get("resp/1?x#y");
    assertEquals("/responses/resp%2F1%3Fx%23y", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void sdkClientHeaderCarriesSingleGenerationMarker() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody("{\"id\":\"resp_1\"}"));
    client.responses().get("resp_1");
    assertEquals(
        "java-sdk/" + SdkInfo.VERSION + "/responses3",
        server.takeRequest(5, TimeUnit.SECONDS).getHeader("x-dashscope-sdk-client"));
  }

  @Test
  void deleteReturnsIdDeleted() throws Exception {
    server.enqueue(
        new MockResponse().setResponseCode(200).setBody("{\"id\":\"resp_1\",\"deleted\":true}"));
    ResponseDeleted d = client.responses().delete("resp_1");
    assertTrue(d.isDeleted());
    assertEquals("resp_1", d.getId());
    RecordedRequest req = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("DELETE", req.getMethod());
    assertEquals("/responses/resp_1", req.getPath());
  }

  @Test
  void relativeDeleteIdsRejectedBeforeIo() {
    server.enqueue(
        new MockResponse().setResponseCode(200).setBody("{\"id\":\"resp_1\",\"deleted\":true}"));
    server.enqueue(
        new MockResponse().setResponseCode(200).setBody("{\"id\":\"resp_1\",\"deleted\":true}"));

    assertThrows(IllegalArgumentException.class, () -> client.responses().delete("."));
    assertThrows(IllegalArgumentException.class, () -> client.responses().delete(".."));

    assertEquals(0, server.getRequestCount());
  }

  @Test
  void nestedHttpErrorMapsToTypedException() {
    server.enqueue(
        new MockResponse()
            .setResponseCode(401)
            .setBody("{\"error\":{\"code\":\"InvalidApiKey\",\"message\":\"bad key\"}}"));
    AuthenticationException e =
        assertThrows(AuthenticationException.class, () -> client.responses().get("resp_1"));
    assertEquals("InvalidApiKey", e.getCode());
  }

  @Test
  void http200BusinessErrorFillsEnvelopeWhenNotRaising() throws Exception {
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
              .setBody("{\"error\":{\"code\":\"InvalidParameter\",\"message\":\"bad input\"}}"));
      StoredResponse r = lax.responses().get("resp_1");
      assertTrue(r.isError());
      assertEquals("InvalidParameter", r.getCode());
      assertEquals("bad input", r.getMessage());
    }
  }

  @Test
  void nullOptionsCoalesceToNone() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setBody("{\"id\":\"resp_1\",\"status\":\"completed\"}"));
    StoredResponse r =
        client
            .responses()
            .create(
                ResponseCreateParams.builder()
                    .model("qwen-plus")
                    .input("hi")
                    .sessionCache(true)
                    .build(),
                null);
    assertEquals("resp_1", r.getId());
    assertEquals(
        "enable", server.takeRequest(5, TimeUnit.SECONDS).getHeader("x-dashscope-session-cache"));
    server.enqueue(new MockResponse().setResponseCode(200).setBody("{\"id\":\"resp_1\"}"));
    assertEquals("resp_1", client.responses().get("resp_1", null).getId());
    server.enqueue(
        new MockResponse().setResponseCode(200).setBody("{\"id\":\"resp_1\",\"deleted\":true}"));
    assertTrue(client.responses().delete("resp_1", null).isDeleted());
  }

  @Test
  void localValidationFailsBeforeRoundTrip() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            client
                .responses()
                .create(
                    ResponseCreateParams.builder()
                        .model("m")
                        .input("hi")
                        .previousResponseId("r")
                        .conversation("c")
                        .build()));
    assertThrows(IllegalArgumentException.class, () -> client.responses().get("  "));
    assertEquals(0, server.getRequestCount());
  }

  @Test
  void asyncCreateRunsOnExecutor() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setBody(
                "{\"id\":\"resp_1\",\"object\":\"response\",\"status\":\"completed\",\"model\":\"qwen-plus\","
                    + "\"output\":[{\"type\":\"message\",\"role\":\"assistant\",\"content\":[{\"type\":\"output_text\",\"text\":\"hi\"}]}]}"));
    AtomicInteger executions = new AtomicInteger();
    try (DashScopeAsyncClient async =
        DashScopeAsyncClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .executor(
                command -> {
                  executions.incrementAndGet();
                  command.run();
                })
            .build()) {
      StoredResponse result = async.responses().create(params()).get(5, TimeUnit.SECONDS);
      assertEquals("hi", result.outputText());
      assertEquals(1, executions.get());
    }
  }

  @Test
  void asyncStreamingEmitsTypedEvents() throws Exception {
    try (DashScopeAsyncClient async =
        DashScopeAsyncClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .build()) {
      server.enqueue(
          new MockResponse()
              .setResponseCode(200)
              .setHeader("Content-Type", "text/event-stream")
              .setBody(DELTA_FRAMES + COMPLETED));
      List<ResponseStreamEvent> events = new ArrayList<>();
      CountDownLatch done = new CountDownLatch(1);
      AtomicReference<Throwable> error = new AtomicReference<>();
      async
          .responses()
          .createStreaming(params())
          .subscribe(
              events::add,
              t -> {
                error.set(t);
                done.countDown();
              },
              done::countDown);
      assertTrue(done.await(10, TimeUnit.SECONDS));
      assertNull(error.get());
      assertEquals(5, events.size());
      assertEquals("response.completed", events.get(events.size() - 1).getType());
    }
  }

  @Test
  void asyncInputItemsNextPage() throws Exception {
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
                  "{\"object\":\"list\",\"data\":[{\"id\":\"msg_1\",\"type\":\"message\"}],"
                      + "\"first_id\":\"msg_1\",\"last_id\":\"msg_1\",\"has_more\":true}"));
      server.enqueue(
          new MockResponse()
              .setResponseCode(200)
              .setBody(
                  "{\"object\":\"list\",\"data\":[{\"id\":\"msg_2\",\"type\":\"message\"}],"
                      + "\"first_id\":\"msg_2\",\"last_id\":\"msg_2\",\"has_more\":false}"));
      AsyncInputItemList page =
          async.responses().inputItems().list("resp_1").get(5, TimeUnit.SECONDS);
      assertTrue(page.hasNextPage());
      AsyncInputItemList next = page.nextPageAsync().get(5, TimeUnit.SECONDS);
      assertEquals("msg_2", next.getData().get(0).getId());
      RecordedRequest first = server.takeRequest();
      RecordedRequest second = server.takeRequest();
      assertEquals("/responses/resp_1/input_items", first.getPath());
      assertEquals("after=msg_1", second.getPath().split("\\?")[1]);
    }
  }
}
