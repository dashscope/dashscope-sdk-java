// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.responses;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.errors.DashScopeException;
import com.alibaba.dashscope.errors.RateLimitException;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.responses.ResponseCreateParams;
import com.alibaba.dashscope.types.responses.ResponseStreamEvent;
import com.alibaba.dashscope.types.responses.StoredResponse;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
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
class ResponsesStreamMockTest {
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

  private static ResponseCreateParams params() {
    return ResponseCreateParams.builder().model("qwen-plus").input("hi").build();
  }

  @Test
  void textAndReasoningStreamsFilterDeltas() throws Exception {
    server.enqueue(sse(DELTA_FRAMES + COMPLETED));
    StringBuilder text = new StringBuilder();
    try (ResponsesStream stream = client.responses().createStreaming(params())) {
      for (String delta : stream.textStream()) {
        text.append(delta);
      }
    }
    assertEquals("你好世界", text.toString());

    server.enqueue(sse(DELTA_FRAMES + COMPLETED));
    StringBuilder reasoning = new StringBuilder();
    try (ResponsesStream stream = client.responses().createStreaming(params())) {
      for (String delta : stream.reasoningStream()) {
        reasoning.append(delta);
      }
    }
    assertEquals("思考", reasoning.toString());
  }

  @Test
  void getFinalResponseReadsTerminalEvent() throws Exception {
    server.enqueue(sse(DELTA_FRAMES + COMPLETED));
    try (ResponsesStream stream = client.responses().createStreaming(params())) {
      StoredResponse finalResponse = stream.getFinalResponse();
      assertEquals("resp_1", finalResponse.getId());
      assertEquals("completed", finalResponse.getStatus());
      assertEquals("你好世界", finalResponse.outputText());
      assertEquals(8, finalResponse.getUsage().getTotalTokens());
      assertEquals("text/event-stream", finalResponse.getHeaders().get("Content-Type"));
    }
    RecordedRequest req = server.takeRequest(5, TimeUnit.SECONDS);
    JsonNode body = JsonSupport.readTree(req.getBody().readUtf8());
    assertTrue(body.path("stream").asBoolean());
  }

  @Test
  void failedAndIncompleteTerminalsReturnWhenRaising() throws Exception {
    for (String status : new String[] {"failed", "incomplete"}) {
      server.enqueue(
          sse(
              "data: {\"type\":\"response."
                  + status
                  + "\",\"response\":{\"id\":\"resp_1\","
                  + "\"status\":\""
                  + status
                  + "\",\"error\":{\"code\":\"InternalError\",\"message\":\"boom\"}}}\n\n"));
      try (ResponsesStream stream = client.responses().createStreaming(params())) {
        StoredResponse response = assertDoesNotThrow(stream::getFinalResponse);
        assertEquals(status, response.getStatus());
        assertEquals("InternalError", response.getCode());
        assertEquals("boom", response.getMessage());
      }
    }
  }

  @Test
  void failedTerminalReturnsEnvelopeWhenNotRaising() throws Exception {
    try (DashScopeClient lax = laxClient()) {
      server.enqueue(
          sse(
              "data:"
                  + " {\"type\":\"response.failed\",\"response\":{\"id\":\"resp_1\",\"status\":\"failed\",\"error\":{\"code\":\"InternalError\",\"message\":\"boom\"}}}\n\n"));
      try (ResponsesStream stream = lax.responses().createStreaming(params())) {
        StoredResponse r = stream.getFinalResponse();
        assertEquals("failed", r.getStatus());
        assertTrue(r.isError());
        assertEquals("InternalError", r.getCode());
      }
    }
  }

  @Test
  void missingTerminalThrows() throws Exception {
    server.enqueue(sse(DELTA_FRAMES)); // 无终态事件
    try (ResponsesStream stream = client.responses().createStreaming(params())) {
      DashScopeException e = assertThrows(DashScopeException.class, stream::getFinalResponse);
      assertTrue(e.getMessage().contains("without a terminal response event"));
    }
  }

  @Test
  void inStreamErrorFrameThrowsMappedException() throws Exception {
    server.enqueue(
        sse(
            "data: {\"type\":\"response.output_text.delta\",\"delta\":\"你\"}\n\n"
                + "data: {\"code\":\"Throttling\",\"message\":\"throttled\"}\n\n"));
    try (ResponsesStream stream = client.responses().createStreaming(params())) {
      List<String> deltas = new ArrayList<>();
      RateLimitException e =
          assertThrows(
              RateLimitException.class,
              () -> {
                for (String d : stream.textStream()) {
                  deltas.add(d);
                }
              });
      assertEquals("Throttling", e.getCode());
      assertEquals(Arrays.asList("你"), deltas);
    }
  }

  @Test
  void streamIsSingleUse() throws Exception {
    server.enqueue(sse(DELTA_FRAMES + COMPLETED));
    try (ResponsesStream stream = client.responses().createStreaming(params())) {
      stream.getFinalResponse();
      assertThrows(IllegalStateException.class, stream::getFinalResponse);
    }
  }

  @Test
  void typedIteratorCarriesEnvelope() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "text/event-stream")
            .setHeader("X-Request-Id", "hdr-r1")
            .setBody(DELTA_FRAMES + COMPLETED));
    try (ResponsesStream stream = client.responses().createStreaming(params())) {
      List<ResponseStreamEvent> events = new ArrayList<>();
      for (ResponseStreamEvent e : stream) {
        events.add(e);
      }
      assertEquals(5, events.size());
      assertEquals("hdr-r1", events.get(0).getRequestId());
      assertEquals(Integer.valueOf(1), events.get(1).getSequenceNumber());
    }
  }
}
