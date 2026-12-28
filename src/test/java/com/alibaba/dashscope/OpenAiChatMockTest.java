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
import com.alibaba.dashscope.types.multimodal.ContentPart;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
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
          + " {\"id\":\"chatcmpl-1\",\"object\":\"chat.completion.chunk\",\"created\":1700000000,\"model\":\"qwen-plus\",\"choices\":[{\"index\":0,\"delta\":{\"role\":\"assistant\",\"content\":\"he\",\"audio\":{\"id\":\"a1\",\"data\":\"QUJD\",\"transcript\":\"hello\",\"expires_at\":1700000060}}}]}\n\n"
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
  void openAiChatTokenLimitsRespectFieldPrecedence() throws Exception {
    assertTokenLimitPrecedence(client.openai().chat().completions()::create);
  }

  @Test
  void batchChatTokenLimitsRespectFieldPrecedence() throws Exception {
    assertTokenLimitPrecedence(client.batchChat().completions()::create);
  }

  private void assertTokenLimitPrecedence(
      Function<ChatCompletionCreateParams, ChatCompletion> create) throws Exception {
    ChatCompletionCreateParams.Builder params =
        ChatCompletionCreateParams.builder()
            .model("qwen4-max")
            .messages(Collections.singletonList(Message.user("hello")));

    JsonNode legacy = requestBody(create, params.maxTokens(99).build());
    assertEquals(99, legacy.path("max_tokens").asInt());
    assertFalse(legacy.has("max_completion_tokens"));

    JsonNode modern = requestBody(create, params.maxTokens(null).maxCompletionTokens(32).build());
    assertEquals(32, modern.path("max_completion_tokens").asInt());
    assertFalse(modern.has("max_tokens"));

    JsonNode both = requestBody(create, params.maxTokens(99).build());
    assertEquals(32, both.path("max_completion_tokens").asInt());
    assertFalse(both.has("max_tokens"));

    JsonNode passthrough =
        requestBody(
            create,
            params
                .maxCompletionTokens(null)
                .extraInput(Collections.singletonMap("max_completion_tokens", 24))
                .parameters(Collections.singletonMap("max_tokens", 77))
                .build());
    assertEquals(24, passthrough.path("max_completion_tokens").asInt());
    assertFalse(passthrough.has("max_tokens"));

    // An explicit JSON-null modern limit means "unset": the real legacy cap must survive and the
    // null key must not reach the wire (Jackson has() is true for explicit nulls).
    JsonNode nullModern =
        requestBody(
            create,
            ChatCompletionCreateParams.builder()
                .model("qwen4-max")
                .messages(Collections.singletonList(Message.user("hello")))
                .maxTokens(99)
                .extraInput(Collections.singletonMap("max_completion_tokens", null))
                .build());
    assertEquals(99, nullModern.path("max_tokens").asInt());
    assertFalse(nullModern.has("max_completion_tokens"));
  }

  private JsonNode requestBody(
      Function<ChatCompletionCreateParams, ChatCompletion> create,
      ChatCompletionCreateParams params)
      throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody(COMPLETION_JSON));
    create.apply(params);
    return JsonSupport.readTree(server.takeRequest(5, TimeUnit.SECONDS).getBody().readUtf8());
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
                    .maxCompletionTokens(32)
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
    JsonNode delta = JsonSupport.mapper().valueToTree(chunks.get(0).delta());
    assertTrue(delta.has("audio"));
    assertEquals("a1", delta.get("audio").get("id").asText());
    assertEquals("QUJD", delta.get("audio").get("data").asText());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/chat/completions", request.getPath());
    JsonNode body = JsonSupport.readTree(request.getBody().readUtf8());
    assertTrue(body.get("stream").asBoolean());
    assertTrue(body.get("stream_options").get("include_usage").asBoolean());
    assertEquals(32, body.path("max_completion_tokens").asInt());
    assertFalse(body.has("max_tokens"));
    assertFalse(body.has("incremental_output"));
  }

  @Test
  void createRetainsMessageAudio() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setBody(
                "{\"id\":\"chatcmpl-audio\",\"object\":\"chat.completion\","
                    + "\"created\":1700000000,\"model\":\"qwen-omni\",\"choices\":[{\"index\":0,"
                    + "\"message\":{\"role\":\"assistant\",\"content\":\"hi\","
                    + "\"audio\":{\"id\":\"a1\",\"data\":\"QUJD\",\"transcript\":\"hello\","
                    + "\"expires_at\":1700000060}},\"finish_reason\":\"stop\"}],"
                    + "\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1,\"total_tokens\":2}}"));
    ChatCompletion result = client.openai().chat().completions().create(params());
    JsonNode message = JsonSupport.mapper().valueToTree(result.getChoices().get(0).getMessage());
    assertTrue(message.has("audio"));
    assertEquals("a1", message.get("audio").get("id").asText());
    assertEquals("QUJD", message.get("audio").get("data").asText());
  }

  @Test
  void createTranslatesTypedMultimodalContent() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody(COMPLETION_JSON));
    Message message =
        Message.userParts(
            Arrays.asList(
                ContentPart.text("describe")
                    .withValue("cache_control", Collections.singletonMap("type", "ephemeral")),
                ContentPart.image("https://example.com/image.png")
                    .withValue("detail", "low")
                    .withValue("min_pixels", 64)
                    .withValue("max_pixels", 2048),
                ContentPart.audioData("QUJD", "wav"),
                ContentPart.video("https://example.com/video.mp4")
                    .withValue("fps", 2.0)
                    .withValue("total_pixels", 4096),
                ContentPart.video(
                        Arrays.asList("https://example.com/f1.png", "https://example.com/f2.png"))
                    .withValue("min_pixels", 64)));
    assertNull(message.getContent());
    assertEquals(5, message.getContentParts().size());

    client
        .openai()
        .chat()
        .completions()
        .create(
            ChatCompletionCreateParams.builder()
                .model("qwen-omni")
                .messages(Collections.singletonList(message))
                .build());

    JsonNode body =
        JsonSupport.readTree(server.takeRequest(5, TimeUnit.SECONDS).getBody().readUtf8());
    JsonNode content = body.get("messages").get(0).get("content");
    assertEquals("text", content.get(0).get("type").asText());
    assertEquals("describe", content.get(0).get("text").asText());
    assertEquals("ephemeral", content.get(0).get("cache_control").get("type").asText());
    assertEquals("image_url", content.get(1).get("type").asText());
    assertEquals(
        "https://example.com/image.png", content.get(1).get("image_url").get("url").asText());
    assertEquals("low", content.get(1).get("image_url").get("detail").asText());
    assertEquals(64, content.get(1).get("min_pixels").asInt());
    assertEquals(2048, content.get(1).get("max_pixels").asInt());
    assertEquals("input_audio", content.get(2).get("type").asText());
    assertEquals("QUJD", content.get(2).get("input_audio").get("data").asText());
    assertEquals("wav", content.get(2).get("input_audio").get("format").asText());
    assertEquals("video_url", content.get(3).get("type").asText());
    assertEquals(
        "https://example.com/video.mp4", content.get(3).get("video_url").get("url").asText());
    assertEquals(2.0, content.get(3).get("fps").asDouble());
    assertEquals(4096, content.get(3).get("total_pixels").asInt());
    assertEquals("video", content.get(4).get("type").asText());
    assertEquals("https://example.com/f1.png", content.get(4).get("video").get(0).asText());
    assertEquals("https://example.com/f2.png", content.get(4).get("video").get(1).asText());
    assertEquals(64, content.get(4).get("min_pixels").asInt());
  }

  @Test
  void asyncCreateTranslatesTypedImageAndAudioUrl() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody(COMPLETION_JSON));
    Message message =
        Message.userParts(
            Arrays.asList(
                ContentPart.image("https://example.com/image.png"),
                ContentPart.audio("https://example.com/audio.mp3").withValue("format", "mp3")));

    asyncClient
        .openai()
        .chat()
        .completions()
        .create(
            ChatCompletionCreateParams.builder()
                .model("qwen-omni")
                .messages(Collections.singletonList(message))
                .build())
        .get(10, TimeUnit.SECONDS);

    JsonNode body =
        JsonSupport.readTree(server.takeRequest(5, TimeUnit.SECONDS).getBody().readUtf8());
    JsonNode content = body.get("messages").get(0).get("content");
    assertEquals("image_url", content.get(0).get("type").asText());
    assertEquals(
        "https://example.com/image.png", content.get(0).get("image_url").get("url").asText());
    assertEquals("input_audio", content.get(1).get("type").asText());
    assertEquals(
        "https://example.com/audio.mp3", content.get(1).get("input_audio").get("data").asText());
    assertEquals("mp3", content.get(1).get("input_audio").get("format").asText());
  }

  @Test
  void nativeOnlyImageOptionFailsBeforeOpenAiRequest() {
    ChatCompletionCreateParams params =
        ChatCompletionCreateParams.builder()
            .model("qwen-vl")
            .messages(
                Collections.singletonList(
                    Message.userParts(
                        Collections.singletonList(
                            ContentPart.image("https://example.com/image.png")
                                .withValue("enable_rotate", true)))))
            .build();

    IllegalArgumentException e =
        assertThrows(
            IllegalArgumentException.class,
            () -> client.openai().chat().completions().create(params));
    assertTrue(e.getMessage().contains("enable_rotate"));
    assertEquals(0, server.getRequestCount());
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
    JsonNode delta = JsonSupport.mapper().valueToTree(chunks.get(0).delta());
    assertTrue(delta.has("audio"));
    assertEquals("a1", delta.get("audio").get("id").asText());
    assertEquals("QUJD", delta.get("audio").get("data").asText());
  }
}
