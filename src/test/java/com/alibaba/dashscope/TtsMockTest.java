// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.errors.ApiConnectionException;
import com.alibaba.dashscope.errors.ApiStatusException;
import com.alibaba.dashscope.errors.ApiTimeoutException;
import com.alibaba.dashscope.errors.BadRequestException;
import com.alibaba.dashscope.errors.DashScopeException;
import com.alibaba.dashscope.errors.RateLimitException;
import com.alibaba.dashscope.errors.SdkException;
import com.alibaba.dashscope.resources.audio.SynthesisSession;
import com.alibaba.dashscope.transport.ws.TaskChannel;
import com.alibaba.dashscope.transport.ws.TaskEvent;
import com.alibaba.dashscope.transport.ws.TaskProtocol;
import com.alibaba.dashscope.transport.ws.WsConnection;
import com.alibaba.dashscope.types.audio.TtsSessionParams;
import com.alibaba.dashscope.types.audio.TtsSynthesisResult;
import com.alibaba.dashscope.types.audio.TtsSynthesizeParams;
import com.alibaba.dashscope.types.common.ResponseStream;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okio.BufferedSource;
import okio.ByteString;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

/** MockWebServer tests for {@code audio.tts} (audio design §11). */
@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class TtsMockTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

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
            .wsBaseUrl(server.url("/api-ws/v1/inference").toString())
            .timeout(Duration.ofSeconds(5))
            .maxRetries(0)
            .raiseOnError(true)
            .build();
  }

  @AfterEach
  void tearDown() throws IOException {
    client.close();
    server.shutdown();
  }

  /** Server-side duplex TTS endpoint: started on run-task; audio+finished on finish-task. */
  private static final class TtsServerSocket extends WebSocketListener {
    final CountDownLatch opened = new CountDownLatch(1);
    final CountDownLatch closed = new CountDownLatch(1);
    final AtomicReference<WebSocket> socket = new AtomicReference<>();
    final BlockingQueue<JsonNode> texts = new LinkedBlockingQueue<>();
    final List<byte[]> audioToSend = new ArrayList<>();
    volatile boolean respondToRun = true;
    volatile boolean respondToFinish = true;

    @Override
    public void onOpen(WebSocket webSocket, okhttp3.Response response) {
      socket.set(webSocket);
      opened.countDown();
    }

    @Override
    public void onMessage(WebSocket webSocket, String text) {
      try {
        JsonNode frame = MAPPER.readTree(text);
        texts.add(frame);
        String action = frame.get("header").get("action").asText();
        String taskId = frame.get("header").get("task_id").asText();
        if ("run-task".equals(action) && respondToRun) {
          send(taskId, "task-started", null);
        } else if ("finish-task".equals(action) && respondToFinish) {
          for (byte[] audio : audioToSend) {
            webSocket.send(ByteString.of(audio));
          }
          send(
              taskId,
              "task-finished",
              "{\"output\":{},\"usage\":{\"input_tokens\":3,\"output_tokens\":0,\"total_tokens\":3}}");
        }
      } catch (IOException e) {
        throw new RuntimeException(e);
      }
    }

    @Override
    public void onClosing(WebSocket webSocket, int code, String reason) {
      webSocket.close(code, reason);
      closed.countDown();
    }

    @Override
    public void onFailure(WebSocket webSocket, Throwable failure, Response response) {
      closed.countDown();
    }

    void awaitOpen() throws InterruptedException {
      assertTrue(opened.await(10, TimeUnit.SECONDS), "server socket never opened");
    }

    void send(String taskId, String event, String payloadJson) {
      String payload = payloadJson != null ? payloadJson : "{}";
      socket
          .get()
          .send(
              "{\"header\":{\"task_id\":\""
                  + taskId
                  + "\",\"event\":\""
                  + event
                  + "\"},\"payload\":"
                  + payload
                  + "}");
    }

    JsonNode nextText() throws InterruptedException {
      JsonNode frame = texts.poll(10, TimeUnit.SECONDS);
      assertNotNull(frame, "timed out waiting for a client text frame");
      return frame;
    }
  }

  private TtsServerSocket enqueueUpgrade() {
    TtsServerSocket listener = new TtsServerSocket();
    server.enqueue(new MockResponse().withWebSocketUpgrade(listener));
    return listener;
  }

  private static MockResponse sse(String body) {
    return new MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "text/event-stream")
        .setBody(body);
  }

  @Test
  void legacyByteArrayDescriptorsStillInvokeBothTtsServices() throws Throwable {
    TtsSynthesizeParams params =
        TtsSynthesizeParams.builder().model("cosyvoice-v3-flash").text("hello").build();
    RequestOptions options = RequestOptions.builder().header("X-Legacy-Caller", "true").build();
    Class<?> facadeType = client.audio().tts().getClass();
    Class<?> httpType = Class.forName("com.alibaba.dashscope.resources.audio.TtsHttpService");
    for (Class<?> serviceType : Arrays.asList(facadeType, httpType)) {
      for (boolean withOptions : new boolean[] {false, true}) {
        // Resolve the exact JVM descriptors used by callers compiled against 3.0.2.
        MethodType descriptor =
            withOptions
                ? MethodType.methodType(
                    byte[].class, TtsSynthesizeParams.class, RequestOptions.class)
                : MethodType.methodType(byte[].class, TtsSynthesizeParams.class);
        MethodHandle synthesize =
            MethodHandles.publicLookup().findVirtual(serviceType, "synthesize", descriptor);
        Object service = client.audio().tts();
        if (serviceType == httpType) {
          service =
              MethodHandles.publicLookup()
                  .findVirtual(facadeType, "http", MethodType.methodType(httpType))
                  .invoke(service);
        }
        server.enqueue(sse("data: {\"output\":{\"audio\":\"AQID\"}}\n\ndata: [DONE]\n\n"));
        byte[] audio =
            (byte[])
                (withOptions
                    ? synthesize.invoke(service, params, options)
                    : synthesize.invoke(service, params));
        assertArrayEquals(new byte[] {1, 2, 3}, audio);
        RecordedRequest request = server.takeRequest(1, TimeUnit.SECONDS);
        assertNotNull(request);
        assertEquals(withOptions ? "true" : null, request.getHeader("X-Legacy-Caller"));
      }
    }
  }

  @Test
  void httpSynthesizeAggregatesAudioChunks() throws Exception {
    byte[] a1 = {1, 2, 3};
    byte[] a2 = {4, 5};
    server.enqueue(
        sse(
            "data: {\"output\":{\"audio\":\""
                + Base64.getEncoder().encodeToString(a1)
                + "\"}}\n\n"
                + "data: {\"output\":{\"audio\":\""
                + Base64.getEncoder().encodeToString(a2)
                + "\"},\"usage\":{\"input_tokens\":2}}\n\n"
                + "data: [DONE]\n\n"));

    TtsSynthesisResult result =
        client
            .audio()
            .tts()
            .synthesizeResult(
                TtsSynthesizeParams.builder()
                    .model("cosyvoice-v3-flash")
                    .text("你好")
                    .voice("longanyang")
                    .build());

    assertArrayEquals(new byte[] {1, 2, 3, 4, 5}, result.getAudioData());
    assertEquals(5, result.getAudioDataSize());
    assertTrue(result.hasAudioData());
    assertFalse(result.hasAudioUrl());
    assertEquals(1, server.getRequestCount());

    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/services/audio/tts/SpeechSynthesizer", request.getPath());
    assertEquals("enable", request.getHeader("X-DashScope-SSE"));
    JsonNode body = MAPPER.readTree(request.getBody().readUtf8());
    assertEquals("cosyvoice-v3-flash", body.get("model").asText());
    // voice/format live INSIDE input (2.x parity).
    assertEquals("你好", body.get("input").get("text").asText());
    assertEquals("longanyang", body.get("input").get("voice").asText());
  }

  @Test
  void httpSynthesizeReadsUrlFormJsonResponse() throws Exception {
    server.enqueue(
        new MockResponse()
            .setHeader("Content-Type", "application/json")
            .setBody(
                "{\"request_id\":\"url-req\",\"output\":{\"finish_reason\":\"stop\","
                    + "\"audio\":{\"url\":\"http://oss/a.wav\",\"id\":\"audio_1\","
                    + "\"expires_at\":1772697707}},\"usage\":{\"characters\":15}}"));

    TtsSynthesisResult result =
        client
            .audio()
            .tts()
            .synthesizeResult(
                TtsSynthesizeParams.builder()
                    .model("cosyvoice-v3-flash")
                    .text("hello")
                    .voice("longanyang")
                    .build());

    assertEquals("http://oss/a.wav", result.getUrl());
    assertEquals("audio_1", result.getId());
    assertEquals(1772697707L, result.getExpiresAt());
    assertEquals("stop", result.getFinishReason());
    assertEquals("url-req", result.getRequestId());
    assertEquals(15, result.getUsage().getExtra().get("characters"));
    assertTrue(result.hasAudioUrl());
    assertFalse(result.hasAudioData());

    RecordedRequest request = server.takeRequest();
    assertEquals("/services/audio/tts/SpeechSynthesizer", request.getPath());
    String body = request.getBody().readUtf8();
    assertTrue(body.contains("\"text\":\"hello\""));
    assertTrue(body.contains("\"voice\":\"longanyang\""));
  }

  @Test
  void httpSynthesizeIgnoresTopLevelCollisionsWithOutputDerivedFields() throws Exception {
    // Top-level "finishReason"/"url"/"id"/"expiresAt" must never overwrite the values copied
    // out of the output object; these fields are readOutput-only (@JsonIgnore on the model).
    server.enqueue(
        new MockResponse()
            .setHeader("Content-Type", "application/json")
            .setBody(
                "{\"request_id\":\"url-req\",\"output\":{\"finish_reason\":\"stop\","
                    + "\"audio\":{\"url\":\"http://oss/a.wav\",\"id\":\"audio_1\","
                    + "\"expires_at\":1772697707}},\"finishReason\":\"TOPLEVEL\","
                    + "\"url\":\"TOPLEVEL\",\"id\":\"TOPLEVEL\",\"expiresAt\":999}"));

    TtsSynthesisResult result =
        client
            .audio()
            .tts()
            .synthesizeResult(
                TtsSynthesizeParams.builder()
                    .model("cosyvoice-v3-flash")
                    .text("hello")
                    .voice("longanyang")
                    .build());

    assertEquals("http://oss/a.wav", result.getUrl());
    assertEquals("audio_1", result.getId());
    assertEquals(1772697707L, result.getExpiresAt());
    assertEquals("stop", result.getFinishReason());
  }

  @Test
  @Timeout(5)
  void streamRejectsJsonUrlResponseWithActionableError() {
    server.enqueue(
        new MockResponse()
            .setHeader("Content-Type", "application/json")
            .setBody(
                "{\"request_id\":\"url-req\",\"output\":{\"audio\":{\"url\":\"http://oss/a.wav\"}}}"));

    ApiStatusException error =
        assertThrows(
            ApiStatusException.class,
            () ->
                client.audio().tts().stream(
                    TtsSynthesizeParams.builder()
                        .model("cosyvoice-v3-flash")
                        .text("hello")
                        .build()));

    assertEquals("InternalServerError", error.getCode());
    assertEquals("url-req", error.getRequestId());
    assertTrue(error.getMessage().contains("use synthesizeResult()"));
  }

  @Test
  void qwenTtsRoutesToMultimodalGenerationAndReadsAudioDataObject() throws Exception {
    byte[] a1 = {9, 9};
    server.enqueue(
        sse(
            "data: {\"output\":{\"audio\":{\"data\":\""
                + Base64.getEncoder().encodeToString(a1)
                + "\",\"id\":\"aud-1\"}}}\n\n"
                + "data: {\"usage\":{\"input_tokens\":1}}\n\n"
                + "data: [DONE]\n\n"));

    List<byte[]> chunks = new ArrayList<>();
    try (ResponseStream<byte[]> stream =
        client.audio().tts().stream(
            TtsSynthesizeParams.builder().model("qwen3-tts-flash").text("hi").build())) {
      for (byte[] chunk : stream) {
        chunks.add(chunk);
      }
    }

    assertEquals(1, chunks.size());
    assertArrayEquals(new byte[] {9, 9}, chunks.get(0));
    assertEquals(1, server.getRequestCount());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/services/aigc/multimodal-generation/generation", request.getPath());
  }

  @Test
  void streamErrorFrameRaisesWhenItemCannotCarryError() throws Exception {
    byte[] a1 = {1, 2};
    byte[] a2 = {3, 4};
    try (DashScopeClient lax =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .raiseOnError(false)
            .build()) {
      server.enqueue(
          sse(
              "data: {\"output\":{\"audio\":\""
                  + Base64.getEncoder().encodeToString(a1)
                  + "\"}}\n\n"
                  + "data: {\"code\":\"Throttling\",\"message\":\"throttled\"}\n\n"
                  + "data: {\"output\":{\"audio\":\""
                  + Base64.getEncoder().encodeToString(a2)
                  + "\"}}\n\n"));
      List<byte[]> chunks = new ArrayList<>();
      try (ResponseStream<byte[]> stream =
          lax.audio().tts().stream(
              TtsSynthesizeParams.builder().model("qwen3-tts-flash").text("hi").build())) {
        // byte[] items cannot carry an error envelope: even under raiseOnError(false) the
        // error must throw (never silently dropped) and stop the stream before later audio.
        RateLimitException e =
            assertThrows(
                RateLimitException.class,
                () -> {
                  for (byte[] chunk : stream) {
                    chunks.add(chunk);
                  }
                });
        assertEquals("Throttling", e.getCode());
        assertEquals(1, chunks.size());
        assertEquals(2, chunks.get(0).length);
      }
    }
  }

  @Test
  @Timeout(5)
  void http200JsonBusinessErrorThrowsWhenRaiseOnErrorTrue() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/json; charset=utf-8")
            .setHeader("X-Request-Id", "tts-json-header")
            .setBody(
                "{\"code\":\"InvalidParameter\",\"message\":\"voice is unavailable\","
                    + "\"request_id\":\"tts-json-strict\"}"));

    BadRequestException error =
        assertThrows(
            BadRequestException.class,
            () ->
                client
                    .audio()
                    .tts()
                    .synthesizeResult(
                        TtsSynthesizeParams.builder().model("qwen3-tts-flash").text("hi").build()));

    assertEquals("InvalidParameter", error.getCode());
    assertEquals("tts-json-strict", error.getRequestId());
    assertEquals("voice is unavailable", error.getMessage());
    assertEquals(200, error.getStatusCode());
    assertEquals(1, server.getRequestCount());
    RecordedRequest request = server.takeRequest(1, TimeUnit.SECONDS);
    assertNotNull(request);
    assertEquals("POST", request.getMethod());
    assertEquals("/services/aigc/multimodal-generation/generation", request.getPath());
  }

  @Test
  @Timeout(5)
  void http200JsonBusinessErrorThrowsWhenRaiseOnErrorFalse() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/json; charset=utf-8")
            .setHeader("X-Request-Id", "tts-json-lax-header")
            .setBody("{\"code\":\"InvalidParameter\",\"message\":\"voice is unavailable\"}"));

    try (DashScopeClient laxClient =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .timeout(Duration.ofSeconds(2))
            .maxRetries(0)
            .raiseOnError(false)
            .build()) {
      BadRequestException error =
          assertThrows(
              BadRequestException.class,
              () ->
                  laxClient
                      .audio()
                      .tts()
                      .synthesizeResult(
                          TtsSynthesizeParams.builder()
                              .model("qwen3-tts-flash")
                              .text("hi")
                              .build()));

      assertEquals("InvalidParameter", error.getCode());
      assertEquals("tts-json-lax-header", error.getRequestId());
      assertEquals("voice is unavailable", error.getMessage());
      assertEquals(200, error.getStatusCode());
      assertEquals(1, server.getRequestCount());
      RecordedRequest request = server.takeRequest(1, TimeUnit.SECONDS);
      assertNotNull(request);
      assertEquals("POST", request.getMethod());
      assertEquals("/services/aigc/multimodal-generation/generation", request.getPath());
    }
  }

  @Test
  @Timeout(5)
  void httpSynthesizeRejectsPartialAudioOnInvalidBase64WhenRaiseOnErrorTrue() {
    server.enqueue(
        sse(
            "data: {\"output\":{\"audio\":{\"data\":\"AQID\"}}}\n\n"
                + "data: {\"output\":{\"audio\":{\"data\":\"%%%\"}},"
                + "\"request_id\":\"tts-corrupt-strict\"}\n\n"
                + "data: [DONE]\n\n"));

    ApiStatusException error =
        assertThrows(
            ApiStatusException.class,
            () ->
                client
                    .audio()
                    .tts()
                    .synthesizeResult(
                        TtsSynthesizeParams.builder().model("qwen3-tts-flash").text("hi").build()));

    // Match the catalog contract for malformed response data, not a fabricated HTTP 500.
    assertEquals("InternalServerError", error.getCode());
    assertEquals("tts-corrupt-strict", error.getRequestId());
    assertNull(error.getStatusCode());
    assertTrue(error.getCause() instanceof IllegalArgumentException);
    assertEquals(1, server.getRequestCount());
  }

  @Test
  @Timeout(5)
  void httpSynthesizeRejectsPartialAudioOnInvalidBase64WhenRaiseOnErrorFalse() {
    server.enqueue(
        sse("data: {\"output\":{\"audio\":{\"data\":\"AQID\"}}}\n\n"
                + "data: {\"output\":{\"audio\":{\"data\":\"%%%\"}}}\n\n"
                + "data: [DONE]\n\n")
            .setHeader("X-Request-Id", "tts-corrupt-lax-header"));

    try (DashScopeClient laxClient =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .timeout(Duration.ofSeconds(2))
            .maxRetries(0)
            .raiseOnError(false)
            .build()) {
      ApiStatusException error =
          assertThrows(
              ApiStatusException.class,
              () ->
                  laxClient
                      .audio()
                      .tts()
                      .synthesizeResult(
                          TtsSynthesizeParams.builder()
                              .model("qwen3-tts-flash")
                              .text("hi")
                              .build()));

      assertEquals("InternalServerError", error.getCode());
      assertEquals("tts-corrupt-lax-header", error.getRequestId());
      assertNull(error.getStatusCode());
      assertTrue(error.getCause() instanceof IllegalArgumentException);
      assertEquals(1, server.getRequestCount());
    }
  }

  @Test
  @Timeout(5)
  void httpStreamRejectsInvalidBase64AfterAudioWhenRaiseOnErrorTrue() {
    server.enqueue(
        sse(
            "data: {\"output\":{\"audio\":{\"data\":\"BAU=\"}}}\n\n"
                + "data: {\"output\":{\"audio\":{\"data\":\"%%%\"}},"
                + "\"request_id\":\"tts-stream-corrupt-strict\"}\n\n"
                + "data: [DONE]\n\n"));

    try (ResponseStream<byte[]> stream =
        client.audio().tts().stream(
            TtsSynthesizeParams.builder().model("qwen3-tts-flash").text("hi").build())) {
      Iterator<byte[]> chunks = stream.iterator();
      assertTrue(chunks.hasNext());
      assertArrayEquals(new byte[] {4, 5}, chunks.next());
      ApiStatusException error = assertThrows(ApiStatusException.class, chunks::hasNext);
      assertEquals("InternalServerError", error.getCode());
      assertEquals("tts-stream-corrupt-strict", error.getRequestId());
      assertNull(error.getStatusCode());
      assertTrue(error.getCause() instanceof IllegalArgumentException);
      assertEquals(1, server.getRequestCount());
    }
  }

  @Test
  @Timeout(5)
  void httpStreamRejectsInvalidBase64AfterAudioWhenRaiseOnErrorFalse() {
    server.enqueue(
        sse(
            "data: {\"output\":{\"audio\":{\"data\":\"BAU=\"}}}\n\n"
                + "data: {\"output\":{\"audio\":{\"data\":\"%%%\"}},"
                + "\"request_id\":\"tts-stream-corrupt-lax\"}\n\n"
                + "data: [DONE]\n\n"));

    try (DashScopeClient laxClient =
            DashScopeClient.builder()
                .apiKey("test-key")
                .baseUrl(server.url("/").toString())
                .timeout(Duration.ofSeconds(2))
                .maxRetries(0)
                .raiseOnError(false)
                .build();
        ResponseStream<byte[]> stream =
            laxClient.audio().tts().stream(
                TtsSynthesizeParams.builder().model("qwen3-tts-flash").text("hi").build())) {
      Iterator<byte[]> chunks = stream.iterator();
      assertTrue(chunks.hasNext());
      assertArrayEquals(new byte[] {4, 5}, chunks.next());
      ApiStatusException error = assertThrows(ApiStatusException.class, chunks::hasNext);
      assertEquals("InternalServerError", error.getCode());
      assertEquals("tts-stream-corrupt-lax", error.getRequestId());
      assertNull(error.getStatusCode());
      assertTrue(error.getCause() instanceof IllegalArgumentException);
      assertEquals(1, server.getRequestCount());
    }
  }

  @Test
  @Timeout(5)
  void httpStreamBusinessErrorAfterAudioThrowsWhenRaiseOnErrorTrue() {
    server.enqueue(
        sse(
            "data: {\"output\":{\"audio\":{\"data\":\"AQID\"}}}\n\n"
                + "data: {\"code\":\"InvalidParameter\",\"message\":\"synthesis failed\","
                + "\"request_id\":\"tts-sse-strict\"}\n\n"
                + "data: [DONE]\n\n"));

    try (ResponseStream<byte[]> stream =
        client.audio().tts().stream(
            TtsSynthesizeParams.builder().model("qwen3-tts-flash").text("hi").build())) {
      Iterator<byte[]> chunks = stream.iterator();
      assertTrue(chunks.hasNext());
      assertArrayEquals(new byte[] {1, 2, 3}, chunks.next());
      BadRequestException error = assertThrows(BadRequestException.class, chunks::hasNext);
      assertEquals("InvalidParameter", error.getCode());
      assertEquals("tts-sse-strict", error.getRequestId());
      assertEquals("synthesis failed", error.getMessage());
      assertEquals(200, error.getStatusCode());
      assertEquals(1, server.getRequestCount());
    }
  }

  @Test
  @Timeout(5)
  void httpStreamBusinessErrorAfterAudioThrowsWhenRaiseOnErrorFalse() {
    server.enqueue(
        sse(
            "data: {\"output\":{\"audio\":{\"data\":\"AQID\"}}}\n\n"
                + "data: {\"code\":\"InvalidParameter\",\"message\":\"synthesis failed\","
                + "\"request_id\":\"tts-sse-lax\"}\n\n"
                + "data: [DONE]\n\n"));

    try (DashScopeClient laxClient =
            DashScopeClient.builder()
                .apiKey("test-key")
                .baseUrl(server.url("/").toString())
                .timeout(Duration.ofSeconds(2))
                .maxRetries(0)
                .raiseOnError(false)
                .build();
        ResponseStream<byte[]> stream =
            laxClient.audio().tts().stream(
                TtsSynthesizeParams.builder().model("qwen3-tts-flash").text("hi").build())) {
      Iterator<byte[]> chunks = stream.iterator();
      assertTrue(chunks.hasNext());
      assertArrayEquals(new byte[] {1, 2, 3}, chunks.next());
      BadRequestException error = assertThrows(BadRequestException.class, chunks::hasNext);
      assertEquals("InvalidParameter", error.getCode());
      assertEquals("tts-sse-lax", error.getRequestId());
      assertEquals("synthesis failed", error.getMessage());
      assertEquals(200, error.getStatusCode());
      assertEquals(1, server.getRequestCount());
    }
  }

  @Test
  @Timeout(5)
  void httpStreamClosesResponseOnBusinessErrorBeforeCallerCloses() {
    server.enqueue(sse("data: {\"code\":\"InvalidParameter\",\"message\":\"bad\"}\n\n"));
    AtomicBoolean closed = new AtomicBoolean();
    OkHttpClient http = trackingClient(closed);
    try (DashScopeClient tracked =
            DashScopeClient.builder()
                .apiKey("test-key")
                .baseUrl(server.url("/").toString())
                .httpClient(http)
                .maxRetries(0)
                .build();
        ResponseStream<byte[]> stream =
            tracked.audio().tts().stream(
                TtsSynthesizeParams.builder().model("qwen3-tts-flash").text("hi").build())) {
      assertThrows(BadRequestException.class, () -> stream.iterator().hasNext());
      assertTrue(
          closed.get(), "business error must close the response before leaving the iterator");
    } finally {
      http.connectionPool().evictAll();
      http.dispatcher().executorService().shutdown();
    }
  }

  @Test
  @Timeout(5)
  void malformedSseJsonClosesResponseBeforeCallerCloses() {
    server.enqueue(sse("data: {invalid-json\n\n").setHeader("X-Request-Id", "broken-sse"));
    AtomicBoolean closed = new AtomicBoolean();
    OkHttpClient http = trackingClient(closed);
    try (DashScopeClient tracked =
            DashScopeClient.builder()
                .apiKey("test-key")
                .baseUrl(server.url("/").toString())
                .httpClient(http)
                .maxRetries(0)
                .build();
        ResponseStream<byte[]> stream =
            tracked.audio().tts().stream(
                TtsSynthesizeParams.builder().model("qwen3-tts-flash").text("hi").build())) {
      ApiStatusException error =
          assertThrows(ApiStatusException.class, () -> stream.iterator().hasNext());
      assertEquals("InternalServerError", error.getCode());
      assertEquals("broken-sse", error.getRequestId());
      assertTrue(closed.get(), "malformed SSE JSON must close the response immediately");
    } finally {
      http.connectionPool().evictAll();
      http.dispatcher().executorService().shutdown();
    }
  }

  @Test
  @Timeout(5)
  void invalidAudioRepresentationsCloseResponse() {
    AtomicBoolean closed = new AtomicBoolean();
    OkHttpClient http = trackingClient(closed);
    try (DashScopeClient tracked =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .httpClient(http)
            .maxRetries(0)
            .build()) {
      for (String output : new String[] {"{\"audio\":\"%%%\"}", "{\"binary\":\"%%%\"}"}) {
        closed.set(false);
        server.enqueue(sse("data: {\"output\":" + output + ",\"request_id\":\"broken\"}\n\n"));
        try (ResponseStream<byte[]> stream =
            tracked.audio().tts().stream(
                TtsSynthesizeParams.builder().model("qwen3-tts-flash").text("hi").build())) {
          ApiStatusException error =
              assertThrows(ApiStatusException.class, () -> stream.iterator().hasNext());
          assertEquals("broken", error.getRequestId());
          assertTrue(error.getCause() instanceof IllegalArgumentException);
          assertTrue(closed.get());
        }
      }
    } finally {
      http.connectionPool().evictAll();
      http.dispatcher().executorService().shutdown();
    }
  }

  @Test
  @Timeout(5)
  void httpJsonResponsesAreReadCompletelyAndClosedOnErrors() {
    AtomicBoolean closed = new AtomicBoolean();
    OkHttpClient http = trackingClient(closed);
    try (DashScopeClient tracked =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .httpClient(http)
            .maxRetries(0)
            .build()) {
      String padding = new String(new char[70000]).replace('\0', 'x');
      for (String body :
          new String[] {
            "{\"padding\":\"" + padding + "\",\"code\":\"InvalidParameter\",\"message\":\"bad\"}",
            "{invalid-json"
          }) {
        closed.set(false);
        server.enqueue(
            new MockResponse()
                .setHeader("Content-Type", "application/json")
                .setHeader("X-Request-Id", "json-response")
                .setBody(body));
        ApiStatusException error =
            assertThrows(
                ApiStatusException.class,
                () ->
                    tracked
                        .audio()
                        .tts()
                        .synthesizeResult(
                            TtsSynthesizeParams.builder()
                                .model("qwen3-tts-flash")
                                .text("hi")
                                .build()));
        assertEquals("json-response", error.getRequestId());
        assertTrue(closed.get());
        assertEquals(
            body.contains("InvalidParameter") ? "InvalidParameter" : "InternalServerError",
            error.getCode());
      }

      // The URL form is a normal result, but the JSON body must still be fully read and closed.
      closed.set(false);
      server.enqueue(
          new MockResponse()
              .setHeader("Content-Type", "application/json")
              .setBody("{\"output\":{\"audio\":{\"url\":\"http://oss/a.wav\"}}}"));
      TtsSynthesisResult urlResult =
          tracked
              .audio()
              .tts()
              .synthesizeResult(
                  TtsSynthesizeParams.builder().model("qwen3-tts-flash").text("hi").build());
      assertEquals("http://oss/a.wav", urlResult.getUrl());
      assertNull(urlResult.getAudioData());
      assertTrue(closed.get());
    } finally {
      http.connectionPool().evictAll();
      http.dispatcher().executorService().shutdown();
    }
  }

  private static OkHttpClient trackingClient(AtomicBoolean closed) {
    return new OkHttpClient.Builder()
        .addNetworkInterceptor(
            chain -> {
              Response response = chain.proceed(chain.request());
              ResponseBody body = response.body();
              return response
                  .newBuilder()
                  .body(
                      new ResponseBody() {
                        @Override
                        public MediaType contentType() {
                          return body.contentType();
                        }

                        @Override
                        public long contentLength() {
                          return body.contentLength();
                        }

                        @Override
                        public BufferedSource source() {
                          return body.source();
                        }

                        @Override
                        public void close() {
                          closed.set(true);
                          body.close();
                        }
                      })
                  .build();
            })
        .build();
  }

  @Test
  void httpPathRoutingFollowsModelPrefix() throws Exception {
    // Pins the remaining AudioModelRouter table rows (audio design §8); cosyvoice-v3-flash and
    // qwen3-tts-flash are covered by the two tests above.
    String[][] routes = {
      {"qwen-audio-tts", "/services/audio/tts/SpeechSynthesizer"},
      {"qwen-tts", "/services/aigc/multimodal-generation/generation"},
      {"sambert-v1", "/services/audio/tts/SpeechSynthesizer"},
    };
    for (String[] route : routes) {
      server.enqueue(sse("data: [DONE]\n\n"));
      client
          .audio()
          .tts()
          .synthesize(TtsSynthesizeParams.builder().model(route[0]).text("hi").voice("v").build());
      RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
      assertEquals(route[1], request.getPath(), route[0]);
    }
  }

  @Test
  void duplexSessionLifecycle() throws Exception {
    TtsServerSocket socket = enqueueUpgrade();
    socket.audioToSend.add(new byte[] {7, 7});
    socket.audioToSend.add(new byte[] {8});

    try (SynthesisSession tts =
        client
            .audio()
            .tts()
            .createSession(
                TtsSessionParams.builder()
                    .model("cosyvoice-v2")
                    .voice("longxiaochun")
                    .format("mp3")
                    .build())) {
      tts.start();
      socket.awaitOpen();

      JsonNode runTask = socket.nextText();
      assertEquals("run-task", runTask.get("header").get("action").asText());
      JsonNode payload = runTask.get("payload");
      assertEquals("audio", payload.get("task_group").asText());
      assertEquals("tts", payload.get("task").asText());
      assertEquals("SpeechSynthesizer", payload.get("function").asText());
      assertEquals("cosyvoice-v2", payload.get("model").asText());
      assertEquals("longxiaochun", payload.get("parameters").get("voice").asText());
      assertEquals("mp3", payload.get("parameters").get("format").asText());

      tts.sendText("第一段");
      JsonNode continueTask = socket.nextText();
      assertEquals("continue-task", continueTask.get("header").get("action").asText());
      assertEquals("第一段", continueTask.get("payload").get("input").get("text").asText());
      // v2 parity: continue-task payload carries input only.
      assertFalse(continueTask.get("payload").has("model"));

      tts.flush();
      JsonNode flushTask = socket.nextText();
      assertTrue(flushTask.get("payload").get("input").get("flush").asBoolean());

      tts.stop();
      JsonNode finishTask = socket.nextText();
      assertEquals("finish-task", finishTask.get("header").get("action").asText());
      assertFalse(finishTask.get("payload").get("input").has("directive"));

      List<byte[]> chunks = new ArrayList<>();
      for (byte[] chunk : tts.audioChunks()) {
        chunks.add(chunk);
      }
      assertEquals(2, chunks.size());
      assertEquals(2, chunks.get(0).length);
      assertEquals(1, chunks.get(1).length);
      assertNotNull(tts.getFirstPackageDelay());
      assertNotNull(tts.getLastPackageDelay());
      assertEquals(3, tts.getUsage().getTotalTokens());
    }
  }

  @Test
  void pullFirstPackageDelayUsesWireArrivalTime() throws Exception {
    TtsServerSocket socket = enqueueUpgrade();
    try (SynthesisSession tts =
        client
            .audio()
            .tts()
            .createSession(
                TtsSessionParams.builder()
                    .model("cosyvoice-v2")
                    .voice("longxiaochun")
                    .format("mp3")
                    .build())) {
      tts.start();
      socket.nextText();

      tts.sendText("你好");
      long firstTextSentNanos = System.nanoTime();
      socket.nextText();

      // First audio reaches the wire long before the caller stops the session.
      Thread.sleep(200);
      socket.socket.get().send(ByteString.of(new byte[] {1, 2}));
      long audioSentNanos = System.nanoTime();

      // Pull mode: audio sits queued while the caller delays stop() without consuming.
      Thread.sleep(800);
      tts.stop();
      for (byte[] ignored : tts.audioChunks()) {
        // drain
      }

      long wireMs = Duration.ofNanos(audioSentNanos - firstTextSentNanos).toMillis();
      long getterMs = tts.getFirstPackageDelay().toMillis();
      assertTrue(
          Math.abs(getterMs - wireMs) < 400,
          "firstPackageDelay=" + getterMs + "ms should track wire arrival " + wireMs + "ms");
    }
  }

  @Test
  void duplexStartSendsTypedSpeechKnobs() throws Exception {
    TtsServerSocket socket = enqueueUpgrade();
    try (SynthesisSession tts =
        client
            .audio()
            .tts()
            .createSession(
                TtsSessionParams.builder()
                    .model("cosyvoice-v3-flash")
                    .instruction("speak softly")
                    .seed(42)
                    .style(3)
                    .languageHints(Arrays.asList("zh", "en"))
                    .build())) {
      tts.start();
      JsonNode parameters = socket.nextText().get("payload").get("parameters");
      assertEquals("speak softly", parameters.get("instruction").asText());
      assertEquals(42, parameters.get("seed").asInt());
      assertEquals(3, parameters.get("style").asInt());
      assertEquals("zh", parameters.get("language_hints").get(0).asText());
      assertEquals("en", parameters.get("language_hints").get(1).asText());
    }
  }

  @Test
  void flushCarriesExtraInputFieldsAndKeepsFlushFlag() throws Exception {
    TtsServerSocket socket = enqueueUpgrade();
    try (SynthesisSession tts =
        client
            .audio()
            .tts()
            .createSession(TtsSessionParams.builder().model("cosyvoice-v2").build())) {
      tts.start();
      socket.nextText();
      Map<String, Object> extra = new LinkedHashMap<>();
      extra.put("flush", false);
      extra.put("language", "zh");
      tts.flush(extra);

      JsonNode input = socket.nextText().get("payload").get("input");
      assertTrue(input.get("flush").asBoolean());
      assertEquals("zh", input.get("language").asText());
    }
  }

  @Test
  void duplexTaskStartedWaitHonorsRequestOptionsTimeout() {
    TtsServerSocket socket = enqueueUpgrade();
    socket.respondToRun = false;
    try (SynthesisSession tts =
        client
            .audio()
            .tts()
            .createSession(
                TtsSessionParams.builder().model("cosyvoice-v2").build(),
                RequestOptions.builder().timeout(Duration.ofMillis(200)).build())) {
      assertThrows(ApiTimeoutException.class, tts::start);
    }
  }

  @Test
  void eventsAndAudioChunksAreMutuallyExclusive() throws Exception {
    TtsServerSocket socket = enqueueUpgrade();
    socket.audioToSend.add(new byte[] {1});
    try (SynthesisSession tts =
        client
            .audio()
            .tts()
            .createSession(TtsSessionParams.builder().model("cosyvoice-v2").build())) {
      tts.start();
      socket.nextText();
      tts.sendText("x");
      tts.stop();

      // The claim happens when iteration starts, not when the Iterable view is created.
      Iterable<JsonNode> events = tts.events();
      Iterator<JsonNode> eventIterator = events.iterator();
      assertThrows(SdkException.class, () -> tts.audioChunks().iterator());
      assertThrows(SdkException.class, () -> tts.events().iterator());

      // Text events only: audio frames are never part of this stream.
      int count = 0;
      while (eventIterator.hasNext()) {
        JsonNode event = eventIterator.next();
        assertEquals("task-finished", event.path("header").path("event").asText());
        count++;
      }
      assertEquals(1, count);
      assertEquals("task-finished", tts.getLastResponse().getEvent());
      assertThrows(SdkException.class, () -> tts.audioChunks().iterator());
    }
  }

  @Test
  void cancelSendsDirectiveOnceAndNeverAfterTerminal() throws Exception {
    TtsServerSocket socket = enqueueUpgrade();
    try (SynthesisSession tts =
        client
            .audio()
            .tts()
            .createSession(TtsSessionParams.builder().model("cosyvoice-v2").build())) {
      tts.start();
      socket.nextText();
      tts.cancel();
      JsonNode finishTask = socket.nextText();
      assertEquals("finish-task", finishTask.get("header").get("action").asText());
      assertEquals("cancel", finishTask.get("payload").get("input").get("directive").asText());
      // Second cancel and stop: no further frames.
      tts.cancel();
      tts.stop();
      assertNull(socket.texts.poll(300, TimeUnit.MILLISECONDS));
    }
  }

  @Test
  void closeIsNotRestartable() throws Exception {
    enqueueUpgrade();
    SynthesisSession tts =
        client
            .audio()
            .tts()
            .createSession(TtsSessionParams.builder().model("cosyvoice-v2").build());
    tts.start();
    tts.close();
    tts.close();
    SdkException e = assertThrows(SdkException.class, tts::start);
    assertEquals("sdk.ws.IllegalState", e.getCode());
  }

  @Test
  void stopDeadlineIncludesConcurrentReceiveWait() throws Exception {
    assertFinishDeadlineIncludesReceiveWait(false, false);
  }

  @Test
  void cancelDeadlineIncludesConcurrentReceiveWait() throws Exception {
    assertFinishDeadlineIncludesReceiveWait(true, false);
  }

  @Test
  void defaultStopPreservesTimeoutForConcurrentReceiver() throws Exception {
    assertFinishDeadlineIncludesReceiveWait(false, true);
  }

  @Test
  void defaultCancelPreservesTimeoutForConcurrentReceiver() throws Exception {
    assertFinishDeadlineIncludesReceiveWait(true, true);
  }

  private void assertFinishDeadlineIncludesReceiveWait(boolean cancel, boolean assertFirstCause)
      throws Exception {
    TtsServerSocket socket = enqueueUpgrade();
    socket.respondToFinish = false;
    try (SynthesisSession tts =
        client
            .audio()
            .tts()
            .createSession(
                duplexParams(), RequestOptions.builder().timeout(Duration.ofSeconds(30)).build())) {
      tts.start();
      socket.nextText();
      CountDownLatch receiving = new CountDownLatch(1);
      TaskChannel original = observeReceive(tts, receiving);
      CountDownLatch stopped = new CountDownLatch(1);
      AtomicReference<Throwable> stopFailure = new AtomicReference<>();
      AtomicReference<Throwable> receiveFailure = new AtomicReference<>();
      Thread receiver =
          new Thread(
              () -> {
                try {
                  tts.audioChunks().iterator().hasNext();
                } catch (Throwable e) {
                  receiveFailure.set(e);
                }
              },
              "tts-blocked-receiver");
      Thread stopper =
          new Thread(
              () -> {
                try {
                  if (cancel) {
                    tts.cancel(Duration.ofMillis(100));
                  } else {
                    tts.stop(Duration.ofMillis(100));
                  }
                } catch (Throwable e) {
                  stopFailure.set(e);
                } finally {
                  stopped.countDown();
                }
              },
              "tts-short-finish");
      try {
        receiver.start();
        assertTrue(receiving.await(2, TimeUnit.SECONDS), "receiver did not enter recv");
        stopper.start();
        assertTrue(
            stopped.await(1, TimeUnit.SECONDS), "finish waited for the 30s receiver timeout");
        assertTrue(
            stopFailure.get() instanceof ApiTimeoutException, String.valueOf(stopFailure.get()));
        assertTrue(
            socket.closed.await(1, TimeUnit.SECONDS), "finish timeout did not close the socket");
      } finally {
        releaseAndJoin(original, receiver, stopper);
      }
      if (assertFirstCause) {
        assertSame(stopFailure.get(), receiveFailure.get(), "receiver lost the original timeout");
      } else {
        assertTrue(
            receiveFailure.get() == null || receiveFailure.get() instanceof DashScopeException,
            String.valueOf(receiveFailure.get()));
      }
    }
  }

  @Test
  @Timeout(10)
  void malformedReceiveClosesDefaultConnectionAndPreservesFailure() throws Exception {
    TtsServerSocket socket = enqueueUpgrade();
    try (SynthesisSession tts = client.audio().tts().createSession(duplexParams())) {
      tts.start();
      socket.nextText();
      Iterator<byte[]> chunks = tts.audioChunks().iterator();
      socket.socket.get().send("{invalid-json");
      SdkException failure = assertThrows(SdkException.class, chunks::hasNext);
      assertEquals("sdk.ws.ProtocolError", failure.getCode());
      assertAll(
          () ->
              assertTrue(
                  socket.closed.await(1, TimeUnit.SECONDS), "parse failure leaked the socket"),
          () -> assertStableReceiveFailure(tts, chunks, failure));
    }
  }

  @Test
  void interruptedReceiveClosesDefaultConnectionAndPreservesFailure() throws Exception {
    assertInterruptedReceiveCloses(false);
  }

  @Test
  void interruptedReceiveIsolatesIndependentDefaultSession() throws Exception {
    assertInterruptedReceiveCloses(true);
  }

  private void assertInterruptedReceiveCloses(boolean withSurvivor) throws Exception {
    TtsServerSocket socket = enqueueUpgrade();
    RequestOptions options = RequestOptions.builder().timeout(Duration.ofSeconds(30)).build();
    TtsServerSocket survivorSocket = withSurvivor ? enqueueUpgrade() : null;
    try (SynthesisSession tts = client.audio().tts().createSession(duplexParams(), options);
        SynthesisSession survivor =
            withSurvivor ? client.audio().tts().createSession(duplexParams()) : null) {
      tts.start();
      socket.nextText();
      WsConnection connection = AudioTestChannels.physical(tts);
      if (survivor != null) {
        survivor.start();
        survivorSocket.nextText();
        assertFalse(connection == AudioTestChannels.physical(survivor));
      }
      CountDownLatch receiving = new CountDownLatch(1);
      TaskChannel original = observeReceive(tts, receiving);
      Iterator<byte[]> chunks = tts.audioChunks().iterator();
      AtomicReference<Throwable> failure = new AtomicReference<>();
      AtomicBoolean interrupted = new AtomicBoolean();
      CountDownLatch received = new CountDownLatch(1);
      Thread receiver =
          new Thread(
              () -> {
                try {
                  chunks.hasNext();
                } catch (Throwable e) {
                  failure.set(e);
                } finally {
                  interrupted.set(Thread.currentThread().isInterrupted());
                  received.countDown();
                }
              },
              "tts-interrupted-receiver");
      try {
        receiver.start();
        assertTrue(receiving.await(2, TimeUnit.SECONDS));
        receiver.interrupt();
        assertTrue(received.await(1, TimeUnit.SECONDS), "interrupted recv did not return");
        assertTrue(failure.get() instanceof ApiConnectionException, String.valueOf(failure.get()));
        assertEquals(
            "sdk.ConnectionInterrupted", ((ApiConnectionException) failure.get()).getCode());
        assertTrue(interrupted.get(), "interrupt status was lost");
        assertAll(
            () -> assertStableReceiveFailure(tts, chunks, (RuntimeException) failure.get()),
            () ->
                assertTrue(
                    socket.closed.await(1, TimeUnit.SECONDS), "interrupted recv leaked socket"),
            () -> {
              if (withSurvivor) {
                survivor.sendText("still-active");
                assertEquals(
                    "still-active", survivorSocket.nextText().at("/payload/input/text").asText());
                survivor.stop();
                assertFalse(survivor.audioChunks().iterator().hasNext());
              }
            },
            () -> {
              if (withSurvivor) {
                // No task-finished: the retired physical socket must reject every new task.
                assertThrows(
                    SdkException.class,
                    () -> {
                      try (TaskChannel ignored = connection.attach("after-interrupted-tts")) {
                        // A successful attach would allow old audio to leak into a new task.
                      }
                    });
              }
            });
      } finally {
        releaseAndJoin(original, receiver);
      }
    }
  }

  @Test
  void explicitQueueCapacityBoundsStopBuffer() throws Exception {
    TtsServerSocket socket = enqueueUpgrade();
    socket.respondToFinish = false;
    try (SynthesisSession tts =
        client
            .audio()
            .tts()
            .createSession(duplexParams(), RequestOptions.builder().wsQueueCapacity(2).build())) {
      tts.start();
      socket.nextText();
      scriptReceive(tts, audioEvent(1), audioEvent(2), audioEvent(3), finishedEvent(tts));
      SdkException failure =
          assertThrows(SdkException.class, () -> tts.stop(Duration.ofSeconds(1)));
      assertEquals("sdk.ws.QueueCapacityExceeded", failure.getCode());
      assertTrue(delivered(tts).size() <= 2, "session buffer exceeded the explicit capacity");
      assertTrue(
          socket.closed.await(1, TimeUnit.SECONDS),
          "overflow must close the currently leased socket");
    }
  }

  @Test
  void defaultRequestCapacityBoundsSessionBuffer() throws Exception {
    TtsServerSocket socket = enqueueUpgrade();
    socket.respondToFinish = false;
    try (SynthesisSession tts =
        client
            .audio()
            .tts()
            .createSession(duplexParams(), RequestOptions.builder().wsQueueCapacity(2).build())) {
      tts.start();
      socket.nextText();
      scriptReceive(tts, audioEvent(1), audioEvent(2), audioEvent(3), finishedEvent(tts));
      SdkException failure =
          assertThrows(SdkException.class, () -> tts.stop(Duration.ofSeconds(1)));
      assertEquals("sdk.ws.QueueCapacityExceeded", failure.getCode());
      assertTrue(delivered(tts).isEmpty());
      assertTrue(socket.closed.await(1, TimeUnit.SECONDS));
    }
  }

  @Test
  void closeReleasesUnconsumedAudio() throws Exception {
    TtsServerSocket socket = enqueueUpgrade();
    socket.audioToSend.add(new byte[] {1, 2});
    socket.audioToSend.add(new byte[] {3, 4});
    try (SynthesisSession tts =
        client
            .audio()
            .tts()
            .createSession(duplexParams(), RequestOptions.builder().wsQueueCapacity(8).build())) {
      tts.start();
      socket.nextText();
      tts.stop();
      assertEquals(3, delivered(tts).size(), "two audio frames and task-finished must be buffered");
      Iterator<byte[]> chunks = tts.audioChunks().iterator();
      assertTrue(chunks.hasNext());
      tts.close();
      assertTrue(delivered(tts).isEmpty(), "close retained unconsumed binary audio");
      assertFalse(chunks.hasNext(), "close retained a prefetched audio frame");
      assertThrows(java.util.NoSuchElementException.class, chunks::next);
    }
  }

  @Test
  void normalDefaultTerminalExhaustionPreservesBinaryConnectionReuse() throws Exception {
    TtsServerSocket socket = enqueueUpgrade();
    socket.audioToSend.add(new byte[] {7, 8});
    {
      for (int task = 0; task < 2; task++) {
        try (SynthesisSession tts = client.audio().tts().createSession(duplexParams())) {
          tts.start();
          assertEquals("run-task", socket.nextText().path("header").path("action").asText());
          tts.stop();
          assertEquals("finish-task", socket.nextText().path("header").path("action").asText());
          Iterator<byte[]> chunks = tts.audioChunks().iterator();
          assertArrayEquals(new byte[] {7, 8}, chunks.next());
          assertFalse(chunks.hasNext());
        }
      }
      assertEquals(
          1, server.getRequestCount(), "normal terminal close must reuse the physical socket");
    }
  }

  private static TtsSessionParams duplexParams() {
    return TtsSessionParams.builder().model("cosyvoice-v2").voice("longxiaochun").build();
  }

  private static void assertStableReceiveFailure(
      SynthesisSession tts, Iterator<byte[]> chunks, RuntimeException failure) throws Exception {
    // Check state before re-entering hasNext, so the unfixed implementation cannot block this test.
    assertSame(
        failure, sessionField("terminalFailure").get(tts), "recv escaped without a stable failure");
    assertEquals(Boolean.TRUE, sessionField("terminal").get(tts));
    assertSame(failure, assertThrows(RuntimeException.class, chunks::hasNext));
    assertSame(
        failure, assertThrows(RuntimeException.class, () -> tts.sendText("must not be sent")));
  }

  private static Field sessionField(String name) throws Exception {
    Field field = SynthesisSession.class.getDeclaredField(name);
    field.setAccessible(true);
    return field;
  }

  private static Collection<?> delivered(SynthesisSession tts) throws Exception {
    return (Collection<?>) sessionField("delivered").get(tts);
  }

  private static TaskChannel observeReceive(SynthesisSession tts, CountDownLatch entered)
      throws Exception {
    Field field = sessionField("channel");
    TaskChannel original = (TaskChannel) field.get(tts);
    field.set(
        tts,
        new ForwardingChannel(original) {
          @Override
          public TaskEvent recv(Duration timeout) {
            // The caller has acquired its receive/pump lock; leave the blocking operation real.
            entered.countDown();
            return super.recv(timeout);
          }
        });
    return original;
  }

  private static void scriptReceive(SynthesisSession tts, TaskEvent... events) throws Exception {
    Field field = sessionField("channel");
    TaskChannel original = (TaskChannel) field.get(tts);
    Iterator<TaskEvent> input = Arrays.asList(events).iterator();
    // Keep transport overflow from masking the session buffer limit.
    field.set(
        tts,
        new ForwardingChannel(original) {
          @Override
          public TaskEvent recv(Duration timeout) {
            return input.next();
          }
        });
  }

  private static TaskEvent audioEvent(int value) throws Exception {
    Method binary = TaskEvent.class.getDeclaredMethod("binary", ByteBuffer.class);
    binary.setAccessible(true);
    return (TaskEvent) binary.invoke(null, ByteBuffer.wrap(new byte[] {(byte) value}));
  }

  private static TaskEvent finishedEvent(SynthesisSession tts) {
    return TaskProtocol.parse(
        "{\"header\":{\"task_id\":\""
            + tts.getTaskId()
            + "\",\"event\":\"task-finished\"},\"payload\":{}}");
  }

  private static void releaseAndJoin(TaskChannel original, Thread... threads) throws Exception {
    try {
      // Bypass the session lock during cleanup even if the deadline regression is still present.
      original.close();
    } finally {
      for (Thread thread : threads) {
        thread.interrupt();
      }
      for (Thread thread : threads) {
        thread.join(2000);
      }
      for (Thread thread : threads) {
        assertFalse(thread.isAlive(), "test worker leaked: " + thread.getName());
      }
    }
  }

  private static class ForwardingChannel implements TaskChannel {
    private final TaskChannel delegate;

    ForwardingChannel(TaskChannel delegate) {
      this.delegate = delegate;
    }

    @Override
    public void awaitOpen(Duration timeout) {
      delegate.awaitOpen(timeout);
    }

    @Override
    public void release() {
      delegate.release();
    }

    @Override
    public void cancel() {
      delegate.cancel();
    }

    @Override
    public String taskId() {
      return delegate.taskId();
    }

    @Override
    public boolean isTerminalReceived() {
      return delegate.isTerminalReceived();
    }

    @Override
    public TaskEvent terminalEvent() {
      return delegate.terminalEvent();
    }

    @Override
    public com.alibaba.dashscope.transport.ws.WsConnectionInfo connectionInfo() {
      return delegate.connectionInfo();
    }

    @Override
    public void notifyTaskStarted(
        TaskEvent event,
        java.util.function.Consumer<com.alibaba.dashscope.transport.ws.WsTaskInfo> callback) {
      delegate.notifyTaskStarted(event, callback);
    }

    @Override
    public <T> void notifyLifecycle(T info, java.util.function.Consumer<T> callback) {
      delegate.notifyLifecycle(info, callback);
    }

    @Override
    public void sendText(String json) {
      delegate.sendText(json);
    }

    @Override
    public void sendBinary(ByteBuffer data) {
      delegate.sendBinary(data);
    }

    @Override
    public TaskEvent recv(Duration timeout) {
      return delegate.recv(timeout);
    }

    @Override
    public void close() {
      delegate.close();
    }
  }

  @Test
  void audioChunksBeforeStartFailsFastInsteadOfSpinning() {
    try (SynthesisSession tts =
        client
            .audio()
            .tts()
            .createSession(TtsSessionParams.builder().model("cosyvoice-v2").build())) {
      // Regression: iterating an unstarted session must fail fast, not busy-spin.
      assertTimeoutPreemptively(
          Duration.ofSeconds(5),
          () -> {
            SdkException e =
                assertThrows(
                    SdkException.class,
                    () -> {
                      for (byte[] ignored : tts.audioChunks()) {
                        // never reached
                      }
                    });
            assertEquals("sdk.ws.IllegalState", e.getCode());
          });
    }
  }
}
