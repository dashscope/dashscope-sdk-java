// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.errors.AuthenticationException;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.completions.ChatCompletion;
import com.alibaba.dashscope.types.completions.ChatCompletionChunk;
import com.alibaba.dashscope.types.completions.ChatCompletionCreateParams;
import com.alibaba.dashscope.types.messages.Message;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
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
class OpenAiChatMockTest {
  private static final String COMPLETION_JSON =
      "{\"id\":\"chatcmpl-1\",\"object\":\"chat.completion\",\"created\":1700000000,"
          + "\"model\":\"qwen-plus\",\"choices\":[{\"index\":0,"
          + "\"message\":{\"role\":\"assistant\",\"content\":\"hi\"},\"finish_reason\":\"stop\"}],"
          + "\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1,\"total_tokens\":2}}";
  private static final String SSE_FRAMES =
      "data:"
          + " {\"id\":\"chatcmpl-1\",\"object\":\"chat.completion.chunk\",\"created\":1700000000,\"model\":\"qwen-plus\",\"choices\":[{\"index\":0,\"delta\":{\"role\":\"assistant\",\"content\":\"he\"}}]}\n\n"
          + "data:"
          + " {\"id\":\"chatcmpl-1\",\"object\":\"chat.completion.chunk\",\"created\":1700000000,\"model\":\"qwen-plus\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"llo\"},\"finish_reason\":\"stop\"}]}\n\n"
          + "data: [DONE]\n\n";

  private MockWebServer server;
  private DashScopeClient client;
  private DashScopeAsyncClient asyncClient;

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
    asyncClient =
        DashScopeAsyncClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .build();
  }

  @AfterEach
  void tearDown() throws IOException {
    client.close();
    asyncClient.close();
    server.shutdown();
  }

  private static ChatCompletionCreateParams params() {
    return ChatCompletionCreateParams.builder()
        .model("qwen-plus")
        .messages(Collections.singletonList(Message.user("hello")))
        .temperature(0.7)
        .build();
  }

  private static MockResponse sse(String body) {
    return new MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "text/event-stream")
        .setBody(body);
  }

  @Test
  void createSendsFlatBodyWithoutNativeEnvelope() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setHeader("x-request-id", "hdr-chat-1")
            .setBody(COMPLETION_JSON));
    ChatCompletion result = client.openai().chat().completions().create(params());
    assertEquals("hi", result.getChoices().get(0).getMessage().getContent());
    assertEquals("hdr-chat-1", result.getRequestId());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("POST", request.getMethod());
    assertEquals("/chat/completions", request.getPath());
    JsonNode body = JsonSupport.readTree(request.getBody().readUtf8());
    assertEquals("qwen-plus", body.get("model").asText());
    assertTrue(body.get("messages").isArray());
    assertEquals("hello", body.get("messages").get(0).get("content").asText());
    assertEquals(0.7, body.get("temperature").asDouble());
    assertFalse(body.has("input"));
    assertFalse(body.has("parameters"));
    assertFalse(body.has("result_format"));
    assertFalse(body.has("incremental_output"));
    assertFalse(body.has("stream"));
    // Blank model fails in the body builder before any request; canned fallback keeps a
    // pre-fix leak observable as an assertion failure instead of a read-timeout hang.
    server.enqueue(new MockResponse().setResponseCode(200).setBody(COMPLETION_JSON));
    ChatCompletionCreateParams blank =
        ChatCompletionCreateParams.builder()
            .model("   ")
            .messages(Collections.singletonList(Message.user("x")))
            .build();
    assertThrows(
        IllegalArgumentException.class, () -> client.openai().chat().completions().create(blank));
    assertEquals(1, server.getRequestCount());
  }

  @Test
  void extensionKeysAndPassthroughReachTopLevel() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody(COMPLETION_JSON));
    client
        .openai()
        .chat()
        .completions()
        .create(
            ChatCompletionCreateParams.builder()
                .model("qwen-plus")
                .messages(Collections.singletonList(Message.user("x")))
                .repetitionPenalty(1.1)
                .enableThinking(true)
                .topK(20)
                .thinkingBudget(4096)
                .enableSearch(true)
                .searchOptions(Collections.singletonMap("forced_search", Boolean.TRUE))
                .extraInput(Collections.singletonMap("custom_key", "v"))
                .build());
    JsonNode body =
        JsonSupport.readTree(server.takeRequest(5, TimeUnit.SECONDS).getBody().readUtf8());
    assertEquals(1.1, body.get("repetition_penalty").asDouble());
    assertTrue(body.get("enable_thinking").asBoolean());
    assertEquals(20, body.get("top_k").asInt());
    assertEquals(4096, body.get("thinking_budget").asInt());
    assertTrue(body.get("enable_search").asBoolean());
    assertTrue(body.get("search_options").get("forced_search").asBoolean());
    assertEquals("v", body.get("custom_key").asText());
  }

  @Test
  void createStreamingSendsStreamTrueAndParsesDeltaFrames() throws Exception {
    server.enqueue(sse(SSE_FRAMES));
    List<ChatCompletionChunk> chunks = new ArrayList<>();
    try (com.alibaba.dashscope.types.common.ResponseStream<ChatCompletionChunk> stream =
        client
            .openai()
            .chat()
            .completions()
            .createStreaming(
                ChatCompletionCreateParams.builder()
                    .model("qwen-plus")
                    .messages(Collections.singletonList(Message.user("hello")))
                    .parameters(
                        Collections.singletonMap(
                            "stream_options",
                            Collections.singletonMap("include_usage", Boolean.TRUE)))
                    .build())) {
      for (ChatCompletionChunk chunk : stream) {
        chunks.add(chunk);
      }
    }
    assertEquals(2, chunks.size());
    assertEquals("he", chunks.get(0).delta().getContent());
    assertEquals("llo", chunks.get(1).delta().getContent());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/chat/completions", request.getPath());
    JsonNode body = JsonSupport.readTree(request.getBody().readUtf8());
    assertTrue(body.get("stream").asBoolean());
    assertTrue(body.get("stream_options").get("include_usage").asBoolean());
    assertFalse(body.has("incremental_output"));
  }

  @Test
  void streamKeyInjectedViaParametersIsRemovedOnCreate() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody(COMPLETION_JSON));
    client
        .openai()
        .chat()
        .completions()
        .create(
            ChatCompletionCreateParams.builder()
                .model("qwen-plus")
                .messages(Collections.singletonList(Message.user("x")))
                .parameters(Collections.singletonMap("stream", Boolean.TRUE))
                .build());
    JsonNode body =
        JsonSupport.readTree(server.takeRequest(5, TimeUnit.SECONDS).getBody().readUtf8());
    assertFalse(body.has("stream"));
  }

  @Test
  void nestedErrorEnvelopeMapsToTypedException() {
    server.enqueue(
        new MockResponse()
            .setResponseCode(401)
            .setBody(
                "{\"error\":{\"message\":\"Incorrect API key provided.\","
                    + "\"type\":\"invalid_request_error\",\"param\":null,\"code\":\"invalid_api_key\"}}"));
    AuthenticationException e =
        assertThrows(
            AuthenticationException.class,
            () -> client.openai().chat().completions().create(params()));
    assertEquals("invalid_api_key", e.getCode());
  }

  @Test
  void asyncCreateAndStreamingTwins() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody(COMPLETION_JSON));
    ChatCompletion result =
        asyncClient.openai().chat().completions().create(params()).get(10, TimeUnit.SECONDS);
    assertEquals("hi", result.getChoices().get(0).getMessage().getContent());
    assertEquals("/chat/completions", server.takeRequest(5, TimeUnit.SECONDS).getPath());

    server.enqueue(sse(SSE_FRAMES));
    List<ChatCompletionChunk> chunks = new ArrayList<>();
    CountDownLatch done = new CountDownLatch(1);
    AtomicReference<Throwable> error = new AtomicReference<>();
    asyncClient
        .openai()
        .chat()
        .completions()
        .createStreaming(params())
        .subscribe(
            chunks::add,
            e -> {
              error.set(e);
              done.countDown();
            },
            done::countDown);
    assertTrue(done.await(10, TimeUnit.SECONDS));
    assertNull(error.get());
    assertEquals(2, chunks.size());
    assertEquals("llo", chunks.get(1).delta().getContent());
  }
}
