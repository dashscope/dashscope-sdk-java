// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.batchchat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.ClientOptions;
import com.alibaba.dashscope.DashScopeAsyncClient;
import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.config.ConfigResolver;
import com.alibaba.dashscope.config.ResolvedConfig;
import com.alibaba.dashscope.errors.AuthenticationException;
import com.alibaba.dashscope.errors.InternalServerException;
import com.alibaba.dashscope.shared.SdkInfo;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.completions.ChatCompletion;
import com.alibaba.dashscope.types.completions.ChatCompletionCreateParams;
import com.alibaba.dashscope.types.messages.Message;
import com.alibaba.dashscope.types.multimodal.ContentPart;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.ClearSystemProperty;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@ClearSystemProperty(key = "dashscope.base.url")
@ClearSystemProperty(key = "dashscope.workspace")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class BatchChatMockTest {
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
            .maxRetries(2)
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

  @Test
  void blankModelRejectedBeforeAnyRequest() throws Exception {
    // A queued response keeps the pre-fix behaviour observable as an assertion failure, not a
    // 3600s read timeout: without the guard the request goes out and is answered.
    server.enqueue(new MockResponse().setResponseCode(200).setBody("{\"choices\":[]}"));
    ChatCompletionCreateParams blank =
        ChatCompletionCreateParams.builder()
            .model("   ")
            .messages(Collections.singletonList(Message.user("hello")))
            .build();
    assertThrows(
        IllegalArgumentException.class, () -> client.batchChat().completions().create(blank));
    assertEquals(0, server.getRequestCount());
  }

  private static ChatCompletionCreateParams params() {
    return ChatCompletionCreateParams.builder()
        .model("qwen-plus")
        .messages(Collections.singletonList(Message.user("hello")))
        .temperature(0.7)
        .build();
  }

  private static ResolvedConfig config(String baseUrl) {
    return ConfigResolver.resolve(ClientOptions.builder().apiKey("k").baseUrl(baseUrl).build());
  }

  @Test
  void endpointDerivation() {
    ResolvedConfig derived = ConfigResolver.resolve(ClientOptions.builder().apiKey("k").build());
    assertEquals(
        "https://batch.dashscope.aliyuncs.com/compatible-mode/v1/chat/completions",
        BatchChatCompletionsService.endpoint(derived));

    // Explicit roots stay on their configured gateway, including native /api/v1 roots.
    assertEquals(
        "https://dashscope.aliyuncs.com/api/v1/chat/completions",
        BatchChatCompletionsService.endpoint(config("https://dashscope.aliyuncs.com/api/v1")));
    assertEquals(
        "https://dashscope-intl.aliyuncs.com/api/v1/chat/completions",
        BatchChatCompletionsService.endpoint(config("https://dashscope-intl.aliyuncs.com/api/v1")));
    assertEquals(
        "http://localhost:8080/api/v1/chat/completions",
        BatchChatCompletionsService.endpoint(config("http://localhost:8080/api/v1")));
    assertEquals(
        "http://localhost:8080/chat/completions",
        BatchChatCompletionsService.endpoint(config("http://localhost:8080")));
    assertEquals(
        "http://localhost:8080/v1/chat/completions",
        BatchChatCompletionsService.endpoint(config("http://localhost:8080/v1/chat/completions")));
  }

  @Test
  void timeoutBounds() {
    assertEquals(Duration.ofSeconds(3600), BatchChatCompletionsService.effectiveTimeout(null));
    assertEquals(
        Duration.ofSeconds(60),
        BatchChatCompletionsService.effectiveTimeout(Duration.ofSeconds(60)));
    assertEquals(
        Duration.ofSeconds(3600),
        BatchChatCompletionsService.effectiveTimeout(Duration.ofSeconds(3600)));
    assertThrows(
        IllegalArgumentException.class,
        () -> BatchChatCompletionsService.effectiveTimeout(Duration.ofSeconds(59)));
    assertThrows(
        IllegalArgumentException.class,
        () -> BatchChatCompletionsService.effectiveTimeout(Duration.ofSeconds(3601)));
  }

  @Test
  void createSendsOpenAiFlatBodyWithoutStream() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setBody(
                "{\"model\":\"qwen-plus\",\"choices\":[{\"index\":0,"
                    + "\"message\":{\"role\":\"assistant\",\"content\":\"hi\"},\"finish_reason\":\"stop\"}],"
                    + "\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1,\"total_tokens\":2}}"));
    ChatCompletion result = client.batchChat().completions().create(params());
    assertEquals("hi", result.getChoices().get(0).getMessage().getContent());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/chat/completions", request.getPath());
    JsonNode body = JsonSupport.readTree(request.getBody().readUtf8());
    assertEquals("qwen-plus", body.get("model").asText());
    assertTrue(body.get("messages").isArray());
    assertEquals("hello", body.get("messages").get(0).get("content").asText());
    assertEquals(0.7, body.get("temperature").asDouble());
    assertFalse(body.has("stream"));
    assertFalse(body.has("input"));
    assertFalse(body.has("parameters"));
  }

  @Test
  void asyncCreateMapsTypedPartsToOpenAiFormatWithoutStreaming() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody("{\"choices\":[]}"));
    Message message =
        Message.userParts(
            Arrays.asList(
                ContentPart.text("describe"),
                ContentPart.image("https://example.com/image.png").withValue("detail", "low")));
    asyncClient
        .batchChat()
        .completions()
        .create(
            ChatCompletionCreateParams.builder()
                .model("qwen4-max")
                .messages(Collections.singletonList(message))
                .parameters(Collections.singletonMap("stream", true))
                .build())
        .get(10, TimeUnit.SECONDS);

    JsonNode body =
        JsonSupport.readTree(server.takeRequest(5, TimeUnit.SECONDS).getBody().readUtf8());
    assertEquals(
        JsonSupport.readTree(
            "[{\"type\":\"text\",\"text\":\"describe\"},"
                + "{\"type\":\"image_url\",\"image_url\":{\"url\":\"https://example.com/image.png\",\"detail\":\"low\"}}]"),
        body.at("/messages/0/content"));
    assertFalse(body.has("stream"));
  }

  @Test
  void createPreservesAlreadyCompatibleContentParts() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody("{\"choices\":[]}"));
    Map<String, Object> image = new LinkedHashMap<>();
    image.put("type", "image_url");
    image.put("image_url", Collections.singletonMap("url", "https://example.com/image.png"));
    image.put("max_pixels", 2048);
    client
        .batchChat()
        .completions()
        .create(
            ChatCompletionCreateParams.builder()
                .model("qwen4-max")
                .messages(
                    Collections.singletonList(
                        Message.userParts(Collections.singletonList(ContentPart.fromMap(image)))))
                .build());

    JsonNode body =
        JsonSupport.readTree(server.takeRequest(5, TimeUnit.SECONDS).getBody().readUtf8());
    assertEquals(
        JsonSupport.readTree(
            "{\"type\":\"image_url\",\"image_url\":{\"url\":\"https://example.com/image.png\"},\"max_pixels\":2048}"),
        body.at("/messages/0/content/0"));
  }

  @Test
  void explicitNativeBaseUrlReceivesBatchRequest() throws Exception {
    client.close();
    client =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/api/v1").toString())
            .maxRetries(0)
            .build();
    server.enqueue(new MockResponse().setResponseCode(200).setBody("{\"choices\":[]}"));

    client.batchChat().completions().create(params());

    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/api/v1/chat/completions", request.getPath());
  }

  @Test
  void sdkClientHeaderCarriesSingleGenerationMarker() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setBody(
                "{\"model\":\"qwen-plus\",\"choices\":[{\"index\":0,"
                    + "\"message\":{\"role\":\"assistant\",\"content\":\"hi\"},\"finish_reason\":\"stop\"}]}"));
    client.batchChat().completions().create(params());
    assertEquals(
        "java-sdk/" + SdkInfo.VERSION + "/batch_chat3",
        server.takeRequest(5, TimeUnit.SECONDS).getHeader("x-dashscope-sdk-client"));
  }

  @Test
  void createDefaultsToZeroRetries() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(500).setBody("{}"));
    assertThrows(
        InternalServerException.class, () -> client.batchChat().completions().create(params()));
    assertEquals(1, server.getRequestCount());
  }

  @Test
  void explicitMaxRetriesHonored() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(500).setBody("{}"));
    server.enqueue(new MockResponse().setResponseCode(500).setBody("{}"));
    assertThrows(
        InternalServerException.class,
        () ->
            client
                .batchChat()
                .completions()
                .create(params(), RequestOptions.builder().maxRetries(1).build()));
    assertEquals(2, server.getRequestCount());
  }

  @Test
  void nestedErrorMapsToTypedException() {
    server.enqueue(
        new MockResponse()
            .setResponseCode(401)
            .setBody("{\"error\":{\"code\":\"InvalidApiKey\",\"message\":\"bad key\"}}"));
    AuthenticationException e =
        assertThrows(
            AuthenticationException.class, () -> client.batchChat().completions().create(params()));
    assertEquals("InvalidApiKey", e.getCode());
  }

  @Test
  void parametersPassthroughFlattensToTopLevel() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody("{\"choices\":[]}"));
    client
        .batchChat()
        .completions()
        .create(
            ChatCompletionCreateParams.builder()
                .model("qwen-plus")
                .messages(Collections.singletonList(Message.user("x")))
                .parameters(Collections.singletonMap("enable_thinking", Boolean.TRUE))
                .build());
    JsonNode body =
        JsonSupport.readTree(server.takeRequest(5, TimeUnit.SECONDS).getBody().readUtf8());
    assertTrue(body.get("enable_thinking").asBoolean());
  }

  @Test
  void typedSamplingAndThinkingParamsReachTheWire() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody("{\"choices\":[]}"));
    client
        .batchChat()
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
                .build());
    JsonNode body =
        JsonSupport.readTree(server.takeRequest(5, TimeUnit.SECONDS).getBody().readUtf8());
    assertTrue(body.has("repetition_penalty"), "repetition_penalty must be forwarded");
    assertEquals(1.1, body.get("repetition_penalty").asDouble());
    assertTrue(body.has("enable_thinking"), "enable_thinking must be forwarded");
    assertTrue(body.get("enable_thinking").asBoolean());
    assertTrue(body.has("top_k"), "top_k must be forwarded");
    assertEquals(20, body.get("top_k").asInt());
    assertTrue(body.has("thinking_budget"), "thinking_budget must be forwarded");
    assertEquals(4096, body.get("thinking_budget").asInt());
    assertTrue(body.has("enable_search"), "enable_search must be forwarded");
    assertTrue(body.get("enable_search").asBoolean());
    assertTrue(body.has("search_options"), "search_options must be forwarded");
    assertTrue(body.get("search_options").get("forced_search").asBoolean());
  }

  @Test
  void asyncCreateCompletes() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setBody(
                "{\"model\":\"qwen-plus\",\"choices\":[{\"index\":0,"
                    + "\"message\":{\"role\":\"assistant\",\"content\":\"hi\"}}]}"));
    ChatCompletion result =
        asyncClient
            .batchChat()
            .completions()
            .create(
                ChatCompletionCreateParams.builder()
                    .model("qwen-plus")
                    .messages(Collections.singletonList(Message.user("hello")))
                    .build())
            .get(10, TimeUnit.SECONDS);
    assertEquals("hi", result.getChoices().get(0).getMessage().getContent());
    assertEquals("/chat/completions", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }
}
