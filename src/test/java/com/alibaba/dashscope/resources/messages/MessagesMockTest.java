// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.messages;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.DashScopeAsyncClient;
import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.errors.DashScopeException;
import com.alibaba.dashscope.shared.AnthropicBilling;
import com.alibaba.dashscope.shared.Deprecation;
import com.alibaba.dashscope.shared.SdkInfo;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.messages.AnthropicMessage;
import com.alibaba.dashscope.types.messages.AnthropicStreamEvent;
import com.alibaba.dashscope.types.messages.MessageCreateParams;
import com.alibaba.dashscope.types.messages.ThinkingConfig;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
class MessagesMockTest {
  private static final String MESSAGE_JSON =
      "{\"id\":\"msg_1\",\"type\":\"message\",\"role\":\"assistant\",\"model\":\"qwen-plus\","
          + "\"content\":[{\"type\":\"text\",\"text\":\"你好\"}],\"stop_reason\":\"end_turn\","
          + "\"usage\":{\"input_tokens\":10,\"output_tokens\":7}}";

  private static final String MSG_START =
      "data: {\"type\":\"message_start\",\"message\":{\"id\":\"msg_1\",\"type\":\"message\","
          + "\"role\":\"assistant\",\"model\":\"qwen-plus\",\"content\":[],"
          + "\"usage\":{\"input_tokens\":10,\"cache_read_input_tokens\":5}}}\n\n";
  private static final String TEXT_DELTAS =
      "data:"
          + " {\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"text\",\"text\":\"\"}}\n\n"
          + "data: {\"type\":\"ping\"}\n\n"
          + "data:"
          + " {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"你好\"}}\n\n"
          + "data:"
          + " {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"世界\"}}\n\n"
          + "data: {\"type\":\"content_block_stop\",\"index\":0}\n\n";
  private static final String MSG_END =
      "data:"
          + " {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"end_turn\"},\"usage\":{\"output_tokens\":7}}\n\n"
          + "data: {\"type\":\"message_stop\"}\n\n";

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

  private static MockResponse sse(String body) {
    return new MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "text/event-stream")
        .setBody(body);
  }

  private DashScopeClient laxClient() {
    return DashScopeClient.builder()
        .apiKey("test-key")
        .baseUrl(server.url("/").toString())
        .maxRetries(0)
        .raiseOnError(false)
        .build();
  }

  private static Map<String, Object> msg() {
    Map<String, Object> msg = new LinkedHashMap<>();
    msg.put("role", "user");
    msg.put("content", "hi");
    return msg;
  }

  private static MessageCreateParams params() {
    return MessageCreateParams.builder()
        .model("qwen-plus")
        .maxTokens(1024)
        .messages(Collections.singletonList(msg()))
        .build();
  }

  @Test
  void createSendsVersionHeaderAndFlatBody() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody(MESSAGE_JSON));
    AnthropicMessage m = client.messages().create(params());
    assertEquals("你好", m.text());
    RecordedRequest req = server.takeRequest();
    assertEquals("/v1/messages", req.getPath());
    assertEquals("2023-06-01", req.getHeader("anthropic-version"));
    JsonNode body = JsonSupport.mapper().readTree(req.getBody().readUtf8());
    assertEquals("qwen-plus", body.path("model").asText());
    assertEquals(1024, body.path("max_tokens").asInt());
    assertFalse(body.path("stream").asBoolean(true));
    assertTrue(body.path("messages").isArray());
  }

  @Test
  void sdkClientHeaderCarriesSingleGenerationMarker() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody(MESSAGE_JSON));
    client.messages().create(params());
    assertEquals(
        "java-sdk/" + SdkInfo.VERSION + "/messages3",
        server.takeRequest(5, TimeUnit.SECONDS).getHeader("x-dashscope-sdk-client"));
  }

  @Test
  void validationFailsBeforeRoundtrip() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            client
                .messages()
                .create(
                    MessageCreateParams.builder()
                        .model("qwen-plus")
                        .messages(Collections.singletonList(msg()))
                        .build())); // maxTokens 缺失
    assertThrows(
        IllegalArgumentException.class,
        () -> client.messages().create(params().toBuilder().temperature(2.0).build()));
    assertThrows(
        IllegalArgumentException.class,
        () -> client.messages().create(params().toBuilder().temperature(-0.1).build()));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            client
                .messages()
                .create(params().toBuilder().messages(Collections.emptyList()).build()));
    assertEquals(0, server.getRequestCount());
  }

  @Test
  void toolChoiceStringBecomesObjectAndTemperatureBoundariesPass() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody(MESSAGE_JSON));
    client.messages().create(params().toBuilder().toolChoice("auto").temperature(0.0).build());
    JsonNode body = JsonSupport.mapper().readTree(server.takeRequest().getBody().readUtf8());
    assertEquals("auto", body.path("tool_choice").path("type").asText());
    assertEquals(0.0, body.path("temperature").asDouble(), 0.0001);
    server.enqueue(new MockResponse().setResponseCode(200).setBody(MESSAGE_JSON));
    client.messages().create(params().toBuilder().temperature(1.99).build());
    assertEquals(
        1.99,
        JsonSupport.mapper()
            .readTree(server.takeRequest().getBody().readUtf8())
            .path("temperature")
            .asDouble(),
        0.0001);
  }

  @Test
  void budgetTokensWarnsOnceAndStillSends() {
    // spec §6.8：budget_tokens 弃用警告进程内只一次，仍照常上线（镜像 T5 enableThinking 测试）。
    Deprecation.resetForTest();
    ByteArrayOutputStream buf = new ByteArrayOutputStream();
    PrintStream old = System.err;
    System.setErr(new PrintStream(buf, true));
    ObjectNode b1;
    ObjectNode b2;
    try {
      b1 =
          MessagesSupport.buildBody(
              params().toBuilder()
                  .thinking(ThinkingConfig.builder().type("enabled").budgetTokens(1024).build())
                  .build(),
              false);
      b2 =
          MessagesSupport.buildBody(
              params().toBuilder()
                  .thinking(ThinkingConfig.builder().type("enabled").budgetTokens(2048).build())
                  .build(),
              false);
    } finally {
      System.setErr(old);
    }
    assertEquals(1024, b1.path("thinking").path("budget_tokens").asInt());
    assertEquals(2048, b2.path("thinking").path("budget_tokens").asInt());
    assertEquals(1, buf.toString().split("thinking.budget_tokens is deprecated", -1).length - 1);
  }

  @Test
  void webSearchBillingInjectedAndCallerMarkerWins() throws Exception {
    Map<String, Object> tool = new LinkedHashMap<>();
    tool.put("name", "web_search");
    tool.put("type", "web_search_2025_03_05");
    MessageCreateParams p =
        params().toBuilder()
            .tools(Collections.singletonList(tool))
            .system("You are helpful.")
            .build();
    server.enqueue(new MockResponse().setResponseCode(200).setBody(MESSAGE_JSON));
    client.messages().create(p);
    JsonNode system =
        JsonSupport.mapper().readTree(server.takeRequest().getBody().readUtf8()).path("system");
    assertTrue(system.isArray());
    assertEquals(2, system.size());
    assertEquals("You are helpful.", system.get(0).path("text").asText());
    assertEquals(AnthropicBilling.WEB_SEARCH_BILLING_HEADER, system.get(1).path("text").asText());
    // 已带标识：不重复注入。
    server.enqueue(new MockResponse().setResponseCode(200).setBody(MESSAGE_JSON));
    client
        .messages()
        .create(
            p.toBuilder().system("intro " + AnthropicBilling.WEB_SEARCH_BILLING_HEADER).build());
    JsonNode again =
        JsonSupport.mapper().readTree(server.takeRequest().getBody().readUtf8()).path("system");
    assertTrue(again.isTextual());
  }

  @Test
  void nestedErrorThrowsAndLaxReturnsEnvelope() throws Exception {
    String error =
        "{\"error\":{\"type\":\"invalid_request_error\",\"message\":\"max_tokens required\"}}";
    server.enqueue(new MockResponse().setResponseCode(400).setBody(error));
    DashScopeException e =
        assertThrows(DashScopeException.class, () -> client.messages().create(params()));
    assertEquals("invalid_request_error", e.getCode());
    try (DashScopeClient lax = laxClient()) {
      server.enqueue(new MockResponse().setResponseCode(400).setBody(error));
      AnthropicMessage laxMessage = lax.messages().create(params());
      assertTrue(laxMessage.isError());
      assertEquals("invalid_request_error", laxMessage.getCode());
    }
  }

  @Test
  void textAndThinkingStreamsFilterDeltas() throws Exception {
    String thinking =
        "data:"
            + " {\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"thinking\",\"thinking\":\"\"}}\n\n"
            + "data:"
            + " {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"thinking_delta\",\"thinking\":\"想想\"}}\n\n"
            + "data: {\"type\":\"content_block_stop\",\"index\":0}\n\n";
    server.enqueue(sse(MSG_START + thinking + TEXT_DELTAS + MSG_END));
    try (MessagesStream stream = client.messages().createStreaming(params())) {
      StringBuilder text = new StringBuilder();
      for (String delta : stream.textStream()) {
        text.append(delta);
      }
      assertEquals("你好世界", text.toString());
    }
    server.enqueue(sse(MSG_START + thinking + TEXT_DELTAS + MSG_END));
    try (MessagesStream stream = client.messages().createStreaming(params())) {
      StringBuilder thinkingText = new StringBuilder();
      for (String delta : stream.thinkingStream()) {
        thinkingText.append(delta);
      }
      assertEquals("想想", thinkingText.toString());
    }
    // createStreaming 请求体 stream=true 且带版本头。
    RecordedRequest req = server.takeRequest();
    assertTrue(JsonSupport.mapper().readTree(req.getBody().readUtf8()).path("stream").asBoolean());
    assertEquals("2023-06-01", req.getHeader("anthropic-version"));
  }

  @Test
  void finalMessageAggregatesFullSequence() throws Exception {
    String toolBlock =
        "data:"
            + " {\"type\":\"content_block_start\",\"index\":1,\"content_block\":{\"type\":\"tool_use\",\"id\":\"tu_1\",\"name\":\"get_weather\"}}\n\n"
            + "data:"
            + " {\"type\":\"content_block_delta\",\"index\":1,\"delta\":{\"type\":\"input_json_delta\",\"partial_json\":\"{\\\"city\\\":\\\"HZ\\\"}\"}}\n\n"
            + "data: {\"type\":\"content_block_stop\",\"index\":1}\n\n";
    server.enqueue(
        sse(
            MSG_START
                + TEXT_DELTAS
                + toolBlock
                + "data:"
                + " {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"tool_use\"},\"usage\":{\"output_tokens\":7}}\n\n"
                + "data: {\"type\":\"message_stop\"}\n\n"));
    try (MessagesStream stream = client.messages().createStreaming(params())) {
      AnthropicMessage m = stream.getFinalMessage();
      assertEquals("你好世界", m.text());
      assertEquals("tool_use", m.getStopReason());
      assertEquals("HZ", m.getContent().get(1).getInput().get("city"));
      assertEquals(10, m.getUsage().getInputTokens());
      assertEquals(7, m.getUsage().getOutputTokens());
      assertEquals(5, m.getUsage().getCacheReadInputTokens());
      assertNotNull(m.getHeaders());
    }
  }

  @Test
  void missingMessageStopThrows() throws Exception {
    server.enqueue(sse(MSG_START + TEXT_DELTAS));
    try (MessagesStream stream = client.messages().createStreaming(params())) {
      DashScopeException e = assertThrows(DashScopeException.class, stream::getFinalMessage);
      assertEquals("message stream ended without a message_stop event", e.getMessage());
    }
  }

  @Test
  void laxMidStreamErrorFrameReturnsEnvelope() throws Exception {
    server.enqueue(
        sse(
            MSG_START
                + "data: {\"error\":{\"code\":\"Throttling\",\"message\":\"throttled\"}}\n\n"));
    try (DashScopeClient lax = laxClient();
        MessagesStream stream = lax.messages().createStreaming(params())) {
      AnthropicMessage m = stream.getFinalMessage();
      assertTrue(m.isError());
      assertEquals("Throttling", m.getCode());
    }
  }

  @Test
  void streamIsSingleUse() throws Exception {
    server.enqueue(sse(MSG_START + TEXT_DELTAS + MSG_END));
    try (MessagesStream stream = client.messages().createStreaming(params())) {
      stream.getFinalMessage();
      assertThrows(IllegalStateException.class, stream::getFinalMessage);
    }
  }

  @Test
  void typedIteratorCarriesEnvelope() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "text/event-stream")
            .setHeader("X-Request-Id", "hdr-m1")
            .setBody(MSG_START + TEXT_DELTAS + MSG_END));
    try (MessagesStream stream = client.messages().createStreaming(params())) {
      List<AnthropicStreamEvent> events = new ArrayList<>();
      for (AnthropicStreamEvent event : stream) {
        events.add(event);
      }
      assertEquals(8, events.size());
      assertEquals("hdr-m1", events.get(0).getRequestId());
      assertEquals("message_start", events.get(0).getType());
    }
  }

  @Test
  void asyncCreate() throws Exception {
    try (DashScopeAsyncClient async =
        DashScopeAsyncClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .build()) {
      server.enqueue(new MockResponse().setResponseCode(200).setBody(MESSAGE_JSON));
      AnthropicMessage m = async.messages().create(params()).get(5, TimeUnit.SECONDS);
      assertEquals("你好", m.text());
      assertEquals("/v1/messages", server.takeRequest().getPath());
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
              .setBody(MSG_START + TEXT_DELTAS + MSG_END));
      List<AnthropicStreamEvent> events = new ArrayList<>();
      CountDownLatch done = new CountDownLatch(1);
      AtomicReference<Throwable> error = new AtomicReference<>();
      async
          .messages()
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
      assertEquals(8, events.size());
      assertEquals("message_stop", events.get(events.size() - 1).getType());
    }
  }
}
