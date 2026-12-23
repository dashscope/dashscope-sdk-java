// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.errors.ApiConnectionException;
import com.alibaba.dashscope.errors.ApiTimeoutException;
import com.alibaba.dashscope.errors.SdkException;
import com.alibaba.dashscope.resources.audio.RealtimeListener;
import com.alibaba.dashscope.resources.audio.RealtimeSession;
import com.alibaba.dashscope.types.audio.RealtimeEvent;
import com.alibaba.dashscope.types.audio.RealtimeParams;
import com.alibaba.dashscope.types.audio.UpdateSessionParams;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import okhttp3.MediaType;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okhttp3.mockwebserver.SocketPolicy;
import okio.Buffer;
import okio.BufferedSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

/** MockWebServer tests for {@code audio.realtime} (audio design §1.3/§11). */
@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@ClearEnvironmentVariable(key = "DASHSCOPE_WEBSOCKET_OMNI_BASE_URL")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class RealtimeMockTest {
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
            // Deliberately dead: realtime must NOT honor the ws base-url override (audio design
            // §2).
            .wsBaseUrl("http://127.0.0.1:1/api-ws/v1/inference")
            .timeout(Duration.ofSeconds(5))
            .maxRetries(0)
            .build();
  }

  @AfterEach
  void tearDown() throws IOException {
    client.close();
    server.shutdown();
  }

  /** Server-side realtime endpoint: records frames; finishes the session on session.finish. */
  private static final class RealtimeServerSocket extends WebSocketListener {
    final CountDownLatch opened = new CountDownLatch(1);
    final CountDownLatch closed = new CountDownLatch(1);
    final AtomicReference<WebSocket> socket = new AtomicReference<>();
    final AtomicReference<Integer> closeCode = new AtomicReference<>();
    final BlockingQueue<JsonNode> texts = new LinkedBlockingQueue<>();
    volatile boolean replyToFinish = true;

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
        if (replyToFinish && "session.finish".equals(frame.path("type").asText())) {
          send("{\"type\":\"session.finished\",\"session\":{\"id\":\"sess-1\"}}");
        }
      } catch (IOException e) {
        throw new RuntimeException(e);
      }
    }

    @Override
    public void onClosing(WebSocket webSocket, int code, String reason) {
      closeCode.set(code);
      webSocket.close(code, reason);
    }

    @Override
    public void onClosed(WebSocket webSocket, int code, String reason) {
      closed.countDown();
    }

    void awaitOpen() throws InterruptedException {
      assertTrue(opened.await(10, TimeUnit.SECONDS), "server socket never opened");
    }

    void send(String json) {
      socket.get().send(json);
    }

    JsonNode nextText() throws InterruptedException {
      JsonNode frame = texts.poll(10, TimeUnit.SECONDS);
      assertNotNull(frame, "timed out waiting for a client text frame");
      return frame;
    }
  }

  private RealtimeServerSocket enqueueUpgrade() {
    RealtimeServerSocket listener = new RealtimeServerSocket();
    server.enqueue(new MockResponse().withWebSocketUpgrade(listener));
    return listener;
  }

  @Test
  void typedEventsExposeCommonFields() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    try (RealtimeSession session = connect("qwen3.8-omni-flash-realtime")) {
      socket.awaitOpen();
      socket.send("{\"type\":\"session.created\",\"session\":{\"id\":\"s-9\"}}");
      socket.send("{\"type\":\"response.audio.delta\",\"delta\":\"AQID\"}");
      Iterator<RealtimeEvent> events = session.typedEvents().iterator();
      RealtimeEvent created = events.next();
      assertEquals(RealtimeEvent.Type.SESSION_CREATED, created.getType());
      assertEquals("s-9", created.getSessionId());
      RealtimeEvent audio = events.next();
      assertEquals(RealtimeEvent.Type.AUDIO_DELTA, audio.getType());
      assertArrayEquals(new byte[] {1, 2, 3}, audio.getAudio());
      assertThrows(SdkException.class, () -> session.events().iterator());
    }
  }

  @Test
  void connectDerivesRealtimeUrlFromHttpBaseUrlIgnoringWsOverride() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    try (RealtimeSession rt =
        client
            .audio()
            .realtime()
            .connect(RealtimeParams.builder().model("qwen3-omni-flash-realtime").build())) {
      socket.awaitOpen();
      RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
      assertNotNull(request);
      assertEquals("/api-ws/v1/realtime?model=qwen3-omni-flash-realtime", request.getPath());
    }
  }

  @Test
  void concurrentConnectWaitsForSameHandshakeAndSeesItsFailure() throws Exception {
    enqueueUpgrade();
    try (RealtimeSession session = connect("qwen3.8-omni-flash-realtime")) {
      assertNotNull(server.takeRequest(5, TimeUnit.SECONDS));
      session.close();
      server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE));
      java.util.concurrent.ExecutorService callers =
          java.util.concurrent.Executors.newFixedThreadPool(2);
      try {
        java.util.concurrent.Future<?> first = callers.submit(session::connect);
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS));
        CountDownLatch secondEntered = new CountDownLatch(1);
        java.util.concurrent.Future<?> second =
            callers.submit(
                () -> {
                  secondEntered.countDown();
                  session.connect();
                });
        assertTrue(secondEntered.await(5, TimeUnit.SECONDS));
        assertThrows(
            java.util.concurrent.TimeoutException.class,
            () -> second.get(100, TimeUnit.MILLISECONDS));
        session.close();
        java.util.concurrent.ExecutionException firstFailure =
            assertThrows(
                java.util.concurrent.ExecutionException.class,
                () -> first.get(5, TimeUnit.SECONDS));
        java.util.concurrent.ExecutionException secondFailure =
            assertThrows(
                java.util.concurrent.ExecutionException.class,
                () -> second.get(5, TimeUnit.SECONDS));
        assertTrue(firstFailure.getCause() instanceof ApiConnectionException);
        assertSame(firstFailure.getCause(), secondFailure.getCause());
      } finally {
        session.close();
        callers.shutdownNow();
        assertTrue(callers.awaitTermination(5, TimeUnit.SECONDS));
      }
    }
  }

  @Test
  void interruptedConnectOnOpenSessionKeepsLiveConnection() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    try (RealtimeSession session = connect("qwen3.8-omni-flash-realtime")) {
      socket.awaitOpen();
      java.util.concurrent.atomic.AtomicReference<Throwable> thrown =
          new java.util.concurrent.atomic.AtomicReference<>();
      Thread caller =
          new Thread(
              () -> {
                Thread.currentThread().interrupt();
                try {
                  session.connect();
                } catch (Throwable error) {
                  thrown.set(error);
                }
              });
      caller.start();
      caller.join(5000);
      assertFalse(caller.isAlive(), "connect did not return");
      assertNull(thrown.get(), "connect failed: " + thrown.get());
      assertFalse(socket.closed.await(200, TimeUnit.MILLISECONDS), "live socket was cancelled");
      socket.send("{\"type\":\"session.created\",\"session\":{\"id\":\"live\"}}");
      JsonNode event = session.events().iterator().next();
      assertEquals("session.created", event.path("type").asText());
    }
  }

  @Test
  void concurrentHandshakeTimeoutFailsAllWaitersWithSameError() throws Exception {
    enqueueUpgrade();
    RequestOptions options = RequestOptions.builder().timeout(Duration.ofSeconds(1)).build();
    try (RealtimeSession session =
        client
            .audio()
            .realtime()
            .connect(
                RealtimeParams.builder().model("qwen3.8-omni-flash-realtime").build(), options)) {
      session.close();
      server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE));
      java.util.concurrent.ExecutorService callers =
          java.util.concurrent.Executors.newFixedThreadPool(2);
      try {
        java.util.concurrent.Future<?> first = callers.submit(session::connect);
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS));
        java.util.concurrent.Future<?> second = callers.submit(session::connect);
        java.util.concurrent.ExecutionException firstFailure =
            assertThrows(
                java.util.concurrent.ExecutionException.class,
                () -> first.get(5, TimeUnit.SECONDS));
        java.util.concurrent.ExecutionException secondFailure =
            assertThrows(
                java.util.concurrent.ExecutionException.class,
                () -> second.get(5, TimeUnit.SECONDS));
        assertTrue(firstFailure.getCause() instanceof ApiTimeoutException);
        assertSame(firstFailure.getCause(), secondFailure.getCause());
      } finally {
        session.close();
        callers.shutdownNow();
        assertTrue(callers.awaitTermination(5, TimeUnit.SECONDS));
      }
    }
  }

  @Test
  void handshakeHonorsRequestOptionsTimeout() {
    // The upgrade never completes: the SDK's own handshake latch must honor the per-request
    // timeout instead of falling back to the default connect timeout.
    server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE));
    assertTimeoutPreemptively(
        Duration.ofSeconds(2),
        () -> {
          ApiTimeoutException e =
              assertThrows(
                  ApiTimeoutException.class,
                  () ->
                      client
                          .audio()
                          .realtime()
                          .connect(
                              RealtimeParams.builder().model("qwen3-omni-flash-realtime").build(),
                              RequestOptions.builder().timeout(Duration.ofMillis(200)).build()));
          assertTrue(e.getMessage().contains("websocket handshake after"));
        });
  }

  @Test
  void updateSessionSerializesOnlySetFieldsWithSentinels() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    try (RealtimeSession rt =
        client
            .audio()
            .realtime()
            .connect(RealtimeParams.builder().model("qwen3-omni-flash-realtime").build())) {
      socket.awaitOpen();

      Map<String, Object> extra = new HashMap<>();
      extra.put("custom_flag", "x");
      extra.put("output_audio_format", null); // explicit-null sentinel
      rt.updateSession(
          UpdateSessionParams.builder()
              .modalities(Arrays.asList("text", "audio"))
              .voice("Cherry")
              .enableTurnDetection(false)
              .enableInputAudioTranscription(true)
              .inputAudioTranscriptionModel("gummy-realtime-v1")
              .parameters(extra)
              .build());

      JsonNode frame = socket.nextText();
      assertEquals("session.update", frame.get("type").asText());
      assertTrue(frame.get("event_id").asText().startsWith("event_"));
      JsonNode session = frame.get("session");
      assertEquals("text", session.get("modalities").get(0).asText());
      assertEquals("Cherry", session.get("voice").asText());
      // enableTurnDetection(false) → explicit JSON null (Python parity)
      assertTrue(session.has("turn_detection") && session.get("turn_detection").isNull());
      assertEquals(
          "gummy-realtime-v1", session.get("input_audio_transcription").get("model").asText());
      assertEquals("x", session.get("custom_flag").asText());
      // explicit-null sentinel from the passthrough map
      assertTrue(session.has("output_audio_format") && session.get("output_audio_format").isNull());
      // unset fields are omitted entirely
      assertFalse(session.has("input_audio_format"));
      assertFalse(session.has("audio"));
      assertFalse(session.has("translation"));
    }
  }

  @Test
  void transcriptionConfigCannotOverrideDisableSetBeforeIt() throws Exception {
    UpdateSessionParams params =
        UpdateSessionParams.builder()
            .enableInputAudioTranscription(false)
            .transcription(
                UpdateSessionParams.Transcription.builder()
                    .language("zh")
                    .corpus(Collections.singletonMap("hotwords", "test"))
                    .inputAudioFormat("pcm")
                    .sampleRate(16000)
                    .build())
            .build();
    assertEquals(
        MAPPER.readTree(
            "{\"input_audio_transcription\":null,\"input_audio_format\":\"pcm\",\"sample_rate\":16000}"),
        MAPPER.valueToTree(params.toSessionMap()));
  }

  @Test
  void transcriptionConfigCannotOverrideDisableSetAfterIt() throws Exception {
    UpdateSessionParams params =
        UpdateSessionParams.builder()
            .transcription(
                UpdateSessionParams.Transcription.builder()
                    .language("zh")
                    .corpus(Collections.singletonMap("hotwords", "test"))
                    .inputAudioFormat("pcm")
                    .sampleRate(16000)
                    .build())
            .enableInputAudioTranscription(false)
            .build();
    assertEquals(
        MAPPER.readTree(
            "{\"input_audio_transcription\":null,\"input_audio_format\":\"pcm\",\"sample_rate\":16000}"),
        MAPPER.valueToTree(params.toSessionMap()));
  }

  @Test
  void disabledTranscriptionKeepsNestedAudioFormats() throws Exception {
    UpdateSessionParams params =
        UpdateSessionParams.builder()
            .enableInputAudioTranscription(false)
            .inputAudio(UpdateSessionParams.AudioFormat.of("pcm", 16000))
            .outputAudio(UpdateSessionParams.AudioFormat.of("pcm", 24000))
            .transcription(
                UpdateSessionParams.Transcription.builder()
                    .language("zh")
                    .inputAudioFormat("wav")
                    .sampleRate(8000)
                    .build())
            .build();
    assertEquals(
        MAPPER.readTree(
            "{\"input_audio_transcription\":null,\"audio\":{"
                + "\"input\":{\"format\":{\"type\":\"pcm\",\"sample_rate\":16000}},"
                + "\"output\":{\"format\":{\"type\":\"pcm\",\"sample_rate\":24000}}}}"),
        MAPPER.valueToTree(params.toSessionMap()));
  }

  @Test
  void enabledTranscriptionMergesTypedSettingsWithModel() throws Exception {
    UpdateSessionParams params =
        UpdateSessionParams.builder()
            .enableInputAudioTranscription(true)
            .inputAudioTranscriptionModel("transcriber-test")
            .transcription(
                UpdateSessionParams.Transcription.builder()
                    .language("zh")
                    .corpus(Collections.singletonMap("hotwords", "test"))
                    .build())
            .build();
    assertEquals(
        MAPPER.readTree(
            "{\"input_audio_transcription\":{\"model\":\"transcriber-test\","
                + "\"language\":\"zh\",\"corpus\":{\"hotwords\":\"test\"}}}"),
        MAPPER.valueToTree(params.toSessionMap()));
  }

  @Test
  void typedTranscriptionSettingsApplyWhenEnableIsUnset() throws Exception {
    UpdateSessionParams params =
        UpdateSessionParams.builder()
            .transcription(UpdateSessionParams.Transcription.builder().language("zh").build())
            .build();
    assertEquals(
        MAPPER.readTree("{\"input_audio_transcription\":{\"language\":\"zh\"}}"),
        MAPPER.valueToTree(params.toSessionMap()));
  }

  @Test
  void passthroughTranscriptionStillOverridesExplicitDisable() throws Exception {
    UpdateSessionParams params =
        UpdateSessionParams.builder()
            .enableInputAudioTranscription(false)
            .transcription(UpdateSessionParams.Transcription.builder().language("zh").build())
            .parameters(
                Collections.singletonMap(
                    "input_audio_transcription", Collections.singletonMap("language", "en")))
            .build();
    assertEquals(
        MAPPER.readTree("{\"input_audio_transcription\":{\"language\":\"en\"}}"),
        MAPPER.valueToTree(params.toSessionMap()));
  }

  @Test
  void disabledTypedTranscriptionIsSentAsNullToRealtime() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    try (RealtimeSession session = connect("qwen-audio-3.1-realtime-plus")) {
      socket.awaitOpen();
      session.updateSession(
          UpdateSessionParams.builder()
              .enableInputAudioTranscription(false)
              .transcription(
                  UpdateSessionParams.Transcription.builder()
                      .language("zh")
                      .inputAudioFormat("pcm")
                      .sampleRate(16000)
                      .build())
              .build());
      JsonNode frame = socket.nextText();
      assertEquals("session.update", frame.path("type").asText());
      assertEquals(
          MAPPER.readTree(
              "{\"input_audio_transcription\":null,\"input_audio_format\":\"pcm\",\"sample_rate\":16000}"),
          frame.path("session"));
    }
  }

  @Test
  void updateSessionKeepsLegacyFlatAudioFieldsVerbatim() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    try (RealtimeSession rt =
        client
            .audio()
            .realtime()
            .connect(RealtimeParams.builder().model("qwen3-omni-flash-realtime").build())) {
      socket.awaitOpen();

      rt.updateSession(
          UpdateSessionParams.builder()
              .modalities(Arrays.asList("text", "audio"))
              .inputAudioFormat("pcm")
              .outputAudioFormat("wav")
              .build());

      JsonNode session = socket.nextText().get("session");
      // legacy flat fields must reach the wire unchanged on the OMNI dialect (no nested rewrite;
      // the 3.8 dialects intentionally fold them, see omni38MapsVoiceAndFlatFormatsIntoNestedAudio)
      assertEquals("pcm", session.get("input_audio_format").asText());
      assertEquals("wav", session.get("output_audio_format").asText());
      assertFalse(session.has("audio"));
    }
  }

  @Test
  void updateSessionNestedAudioDoesNotFoldLegacyFlatFields() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    try (RealtimeSession rt =
        client
            .audio()
            .realtime()
            .connect(RealtimeParams.builder().model("qwen3.8-omni-flash-realtime").build())) {
      socket.awaitOpen();

      rt.updateSession(
          UpdateSessionParams.builder()
              .modalities(Arrays.asList("text", "audio"))
              .inputAudio(UpdateSessionParams.AudioFormat.of("pcm", 16000))
              .outputAudioFormat("wav")
              .build());

      JsonNode session = socket.nextText().get("session");
      // Python parity (_omni_session): the nested node carries only the explicitly-set side;
      // the legacy flat output field is never folded into audio.output.format
      JsonNode audio = session.get("audio");
      assertEquals("pcm", audio.get("input").get("format").get("type").asText());
      assertEquals(16000, audio.get("input").get("format").get("sample_rate").asInt());
      assertFalse(audio.has("output"));
      assertFalse(session.has("output_audio_format"));
      assertFalse(session.has("input_audio_format"));
    }
  }

  @Test
  void appendAudioBase64EncodesAndLifecycleFramesFlow() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    try (RealtimeSession rt =
        client
            .audio()
            .realtime()
            .connect(RealtimeParams.builder().model("qwen3-omni-flash-realtime").build())) {
      socket.awaitOpen();

      rt.appendAudio(new byte[] {1, 2, 3});
      JsonNode append = socket.nextText();
      assertEquals("input_audio_buffer.append", append.get("type").asText());
      assertEquals(
          Base64.getEncoder().encodeToString(new byte[] {1, 2, 3}), append.get("audio").asText());

      rt.commit();
      assertEquals("input_audio_buffer.commit", socket.nextText().get("type").asText());

      rt.createResponse("say hi", Collections.singletonList("text"));
      JsonNode create = socket.nextText();
      assertEquals("response.create", create.get("type").asText());
      assertEquals("say hi", create.get("response").get("instructions").asText());
      assertEquals("text", create.get("response").get("modalities").get(0).asText());

      rt.createResponse();
      JsonNode bare = socket.nextText();
      assertEquals("response.create", bare.get("type").asText());
      assertFalse(bare.has("response"));
    }
  }

  @Test
  void appendAudioNullRejectedAsIllegalArgumentWithoutSending() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    try (RealtimeSession rt =
        client
            .audio()
            .realtime()
            .connect(RealtimeParams.builder().model("qwen3-omni-flash-realtime").build())) {
      socket.awaitOpen();
      assertThrows(IllegalArgumentException.class, () -> rt.appendAudio(null));
      rt.appendAudio(new byte[] {1});
      JsonNode append = socket.nextText();
      assertEquals("input_audio_buffer.append", append.get("type").asText());
      assertEquals(
          Base64.getEncoder().encodeToString(new byte[] {1}), append.get("audio").asText());
    }
  }

  @Test
  void appendAudioBase64NullRejectedAsIllegalArgumentWithoutSending() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    try (RealtimeSession rt =
        client
            .audio()
            .realtime()
            .connect(RealtimeParams.builder().model("qwen3-omni-flash-realtime").build())) {
      socket.awaitOpen();
      assertThrows(IllegalArgumentException.class, () -> rt.appendAudioBase64(null));
      rt.appendAudioBase64("AQ==");
      JsonNode append = socket.nextText();
      assertEquals("input_audio_buffer.append", append.get("type").asText());
      assertEquals("AQ==", append.get("audio").asText());
    }
  }

  @Test
  void eventsReplayAndTrackSessionMetrics() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    try (RealtimeSession rt =
        client
            .audio()
            .realtime()
            .connect(RealtimeParams.builder().model("qwen3-omni-flash-realtime").build())) {
      socket.awaitOpen();
      socket.send("{\"type\":\"session.created\",\"session\":{\"id\":\"sess-9\"}}");
      socket.send("{\"type\":\"response.created\",\"response\":{\"id\":\"resp-1\"}}");
      socket.send("{\"type\":\"response.audio.delta\",\"delta\":\"QUJD\"}");
      socket.send("{\"type\":\"response.done\",\"response\":{\"id\":\"resp-1\"}}");

      List<JsonNode> events = new ArrayList<>();
      Iterator<JsonNode> it = rt.events().iterator();
      for (int i = 0; i < 4; i++) {
        assertTrue(it.hasNext());
        events.add(it.next());
      }
      assertEquals("session.created", events.get(0).get("type").asText());
      assertEquals("response.done", events.get(3).get("type").asText());
      assertEquals("sess-9", rt.getSessionId());
      assertEquals("resp-1", rt.getLastResponseId());
      assertNotNull(rt.getFirstAudioDelay());
      assertNull(rt.getFirstTextDelay());

      // response.done seen → a clean remote close ends iteration without error.
      socket.send("{\"type\":\"session.finished\",\"session\":{\"id\":\"sess-9\"}}");
      assertTrue(it.hasNext());
      assertEquals("session.finished", it.next().get("type").asText());
      rt.close();
      assertFalse(it.hasNext());
    }
  }

  @Test
  void earlyDisconnectRaisesConnectionException() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    RealtimeSession rt =
        client
            .audio()
            .realtime()
            .connect(RealtimeParams.builder().model("qwen3-omni-flash-realtime").build());
    socket.awaitOpen();
    socket.send("{\"type\":\"session.created\",\"session\":{\"id\":\"sess-1\"}}");
    socket.socket.get().close(1000, "boom");

    Iterator<JsonNode> it = rt.events().iterator();
    assertTrue(it.hasNext());
    assertEquals("session.created", it.next().get("type").asText());
    ApiConnectionException e = assertThrows(ApiConnectionException.class, it::hasNext);
    assertTrue(e.getMessage().contains("closed before session.finished"));
    rt.close();
  }

  @Test
  void endSessionSendsFinishAndWaitsForFinished() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    try (RealtimeSession rt =
        client
            .audio()
            .realtime()
            .connect(
                RealtimeParams.builder().model("qwen3-livetranslate-flash-realtime").build())) {
      socket.awaitOpen();
      // The server auto-replies session.finished upon session.finish (see listener).
      rt.endSession(Duration.ofSeconds(5));
      JsonNode finish = socket.nextText();
      assertEquals("session.finish", finish.get("type").asText());
      assertTrue(finish.get("event_id").asText().startsWith("event_"));
    }
  }

  @Test
  void qwenAudioDialectRejectsEndSession() throws Exception {
    enqueueUpgrade();
    try (RealtimeSession rt =
        client
            .audio()
            .realtime()
            .connect(RealtimeParams.builder().model("qwen-audio-asr-realtime").build())) {
      assertThrows(UnsupportedOperationException.class, rt::endSession);
      assertThrows(UnsupportedOperationException.class, rt::endSessionAsync);
    }
  }

  @Test
  void staleFailureClosesHandshakeResponseWithoutAffectingNewGeneration() throws Exception {
    RealtimeServerSocket first = enqueueUpgrade();
    try (RealtimeSession rt =
        client
            .audio()
            .realtime()
            .connect(RealtimeParams.builder().model("qwen3-omni-flash-realtime").build())) {
      first.awaitOpen();
      Constructor<?> constructor =
          Class.forName(RealtimeSession.class.getName() + "$Listener")
              .getDeclaredConstructor(RealtimeSession.class, int.class);
      constructor.setAccessible(true);
      WebSocketListener oldListener = (WebSocketListener) constructor.newInstance(rt, 1);
      rt.close();

      RealtimeServerSocket second = enqueueUpgrade();
      rt.connect();
      second.awaitOpen();
      AtomicBoolean responseClosed = new AtomicBoolean();
      ResponseBody body =
          new ResponseBody() {
            @Override
            public MediaType contentType() {
              return null;
            }

            @Override
            public long contentLength() {
              return 0;
            }

            @Override
            public BufferedSource source() {
              return new Buffer();
            }

            @Override
            public void close() {
              responseClosed.set(true);
            }
          };
      try (Response response =
          new Response.Builder()
              .request(new Request.Builder().url(server.url("/")).build())
              .protocol(Protocol.HTTP_1_1)
              .code(403)
              .message("Forbidden")
              .body(body)
              .build()) {
        oldListener.onFailure(
            first.socket.get(), new IOException("late handshake failure"), response);
        assertTrue(responseClosed.get());
      }
      oldListener.onFailure(first.socket.get(), new IOException("late transport failure"), null);
      second.send("{\"type\":\"session.created\",\"session\":{\"id\":\"fresh\"}}");
      Iterator<JsonNode> it = rt.events().iterator();
      assertTrue(it.hasNext());
      assertEquals("fresh", it.next().path("session").path("id").asText());
      rt.createResponse();
      assertEquals("response.create", second.nextText().path("type").asText());
    }
  }

  @Test
  void failureMappingFromOldSocketCannotFailNewHandshake() throws Exception {
    RealtimeServerSocket first = enqueueUpgrade();
    try (RealtimeSession rt = connect("qwen3.8-omni-flash-realtime")) {
      first.awaitOpen();
      WebSocketListener oldListener = listener(rt);
      CountDownLatch mapping = new CountDownLatch(1);
      CountDownLatch release = new CountDownLatch(1);
      CountDownLatch connected = new CountDownLatch(1);
      AtomicReference<Throwable> failure = new AtomicReference<>();
      IOException delayed =
          new IOException("old failure") {
            @Override
            public String getMessage() {
              mapping.countDown();
              try {
                if (!release.await(5, TimeUnit.SECONDS)) {
                  throw new AssertionError("failure mapping was not released");
                }
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
              }
              return "old failure";
            }
          };
      Thread callback = new Thread(() -> oldListener.onFailure(first.socket.get(), delayed, null));
      Thread connector =
          new Thread(
              () -> {
                try {
                  rt.connect();
                } catch (Throwable e) {
                  failure.set(e);
                } finally {
                  connected.countDown();
                }
              });
      try {
        assertNotNull(server.takeRequest(1, TimeUnit.SECONDS));
        callback.start();
        assertTrue(mapping.await(1, TimeUnit.SECONDS));
        rt.close();
        server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE));
        connector.start();
        assertNotNull(server.takeRequest(1, TimeUnit.SECONDS));
        release.countDown();
        callback.join(1000);
        assertFalse(
            connected.await(200, TimeUnit.MILLISECONDS),
            "old callback completed the new handshake: " + failure.get());
        rt.close();
        assertTrue(connected.await(1, TimeUnit.SECONDS), "close did not release handshake wait");
        assertTrue(failure.get() instanceof ApiConnectionException);
      } finally {
        release.countDown();
        rt.close();
        callback.interrupt();
        connector.interrupt();
        callback.join(2000);
        connector.join(2000);
      }
    }
  }

  @Test
  void omni38MapsVoiceAndFlatFormatsIntoNestedAudio() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    try (RealtimeSession rt = connect("qwen3.8-omni-flash-realtime")) {
      socket.awaitOpen();
      rt.updateSession(
          UpdateSessionParams.builder()
              .modalities(Arrays.asList("text", "audio"))
              .voice("longanlingxin")
              .inputAudioFormat("pcm")
              .outputAudioFormat("pcm")
              .enableTurnDetection(false)
              .parameters(Collections.singletonMap("sample_rate", 16000))
              .build());
      assertEquals(
          MAPPER.readTree(
              "{\"modalities\":[\"text\",\"audio\"],\"turn_detection\":null,"
                  + "\"audio\":{\"input\":{\"format\":{\"type\":\"pcm\",\"sample_rate\":16000}},"
                  + "\"output\":{\"format\":{\"type\":\"pcm\"},\"voice\":\"longanlingxin\"}}}"),
          socket.nextText().path("session"));
      rt.createResponse();
      assertFalse(socket.nextText().has("response"));
    }
  }

  @Test
  void omni38KeepsNestedOverridesAndExplicitNulls() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    try (RealtimeSession rt = connect("qwen3.8-omni-flash-realtime")) {
      socket.awaitOpen();
      Map<String, Object> extra = new HashMap<>();
      extra.put(
          "audio", Collections.singletonMap("output", Collections.singletonMap("voice", null)));
      rt.updateSession(
          UpdateSessionParams.builder()
              .voice("ignored")
              .inputAudioFormat("pcm")
              .parameters(extra)
              .build());
      assertEquals(
          MAPPER.readTree(
              "{\"audio\":{\"input\":{\"format\":{\"type\":\"pcm\"}},"
                  + "\"output\":{\"voice\":null}}}"),
          socket.nextText().path("session"));
      rt.updateSession(
          UpdateSessionParams.builder()
              .voice("ignored")
              .parameters(Collections.singletonMap("audio", null))
              .build());
      assertEquals(MAPPER.readTree("{\"audio\":null}"), socket.nextText().path("session"));
    }
  }

  @Test
  void liveTranslate38MapsModalitiesVoiceAndVad() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    try (RealtimeSession rt = connect("qwen3.8-livetranslate-flash-realtime")) {
      socket.awaitOpen();
      rt.updateSession(
          UpdateSessionParams.builder()
              .modalities(Arrays.asList("text", "audio"))
              .voice("longanlingxin")
              .inputAudio(UpdateSessionParams.AudioFormat.of("pcm", 16000))
              .outputAudio(UpdateSessionParams.AudioFormat.of("pcm", 24000))
              .enableTurnDetection(true)
              .turnDetectionType("speaker_detection")
              .translation(UpdateSessionParams.Translation.of("en"))
              .build());
      assertEquals(
          MAPPER.readTree(
              "{\"output_modalities\":[\"text\",\"audio\"],\"translation\":{\"language\":\"en\"},"
                  + "\"audio\":{\"input\":{\"format\":{\"type\":\"pcm\",\"sample_rate\":16000},"
                  + "\"turn_detection\":{\"type\":\"speaker_detection\"}},"
                  + "\"output\":{\"format\":{\"type\":\"pcm\",\"sample_rate\":24000},\"voice\":\"longanlingxin\"}}}"),
          socket.nextText().path("session"));
      rt.updateSession(UpdateSessionParams.builder().enableTurnDetection(false).build());
      assertEquals(
          MAPPER.readTree("{\"audio\":{\"input\":{\"turn_detection\":null}}}"),
          socket.nextText().path("session"));
    }
  }

  @Test
  void liveTranslate38RejectsDisabledInputTranscriptionBeforeSending() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    try (RealtimeSession rt = connect("qwen3.8-livetranslate-flash-realtime")) {
      socket.awaitOpen();
      assertThrows(
          IllegalArgumentException.class,
          () ->
              rt.updateSession(
                  UpdateSessionParams.builder().enableInputAudioTranscription(false).build()));
      assertThrows(
          IllegalArgumentException.class,
          () ->
              rt.updateSession(
                  UpdateSessionParams.builder()
                      .parameters(
                          Collections.singletonMap(
                              "input_audio_transcription", Collections.singletonMap("model", null)))
                      .build()));
      rt.updateSession(UpdateSessionParams.builder().enableInputAudioTranscription(true).build());
      assertEquals("session.update", socket.nextText().path("type").asText());
      assertTrue(socket.texts.isEmpty());
    }
  }

  @Test
  void qwenAudioKeepsFlatConfigurationAndCreatesEmptyResponse() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    try (RealtimeSession rt = connect("qwen-audio-3.0-realtime-plus")) {
      socket.awaitOpen();
      rt.updateSession(
          UpdateSessionParams.builder()
              .voice("longanqian")
              .inputAudioFormat("pcm")
              .outputAudioFormat("pcm")
              .build());
      assertEquals(
          MAPPER.readTree(
              "{\"voice\":\"longanqian\",\"input_audio_format\":\"pcm\","
                  + "\"output_audio_format\":\"pcm\"}"),
          socket.nextText().path("session"));
      rt.createResponse();
      assertEquals(MAPPER.readTree("{}"), socket.nextText().path("response"));
      assertThrows(UnsupportedOperationException.class, rt::endSession);
    }
  }

  @Test
  void disconnectDuringSecondResponseIsNotSuccessfulEof() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    try (RealtimeSession rt = connect("qwen3.8-omni-flash-realtime")) {
      socket.awaitOpen();
      socket.send("{\"type\":\"response.created\",\"response\":{\"id\":\"r1\"}}");
      socket.send(
          "{\"type\":\"response.done\",\"response\":{\"id\":\"r1\",\"status\":\"completed\"}}");
      socket.send("{\"type\":\"response.created\",\"response\":{\"id\":\"r2\"}}");
      socket.socket.get().close(1000, "truncated");
      Iterator<JsonNode> events = rt.events().iterator();
      for (int i = 0; i < 3; i++) {
        events.next();
      }
      assertThrows(ApiConnectionException.class, events::hasNext);
    }
  }

  @Test
  void unrelatedResponseDoneDoesNotCompleteActiveResponse() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    try (RealtimeSession rt = connect("qwen3.8-omni-flash-realtime")) {
      socket.awaitOpen();
      socket.send("{\"type\":\"response.created\",\"response\":{\"id\":\"r2\"}}");
      socket.send(
          "{\"type\":\"response.done\",\"response\":{\"id\":\"r1\",\"status\":\"completed\"}}");
      socket.socket.get().close(1000, "truncated");
      Iterator<JsonNode> events = rt.events().iterator();
      events.next();
      events.next();
      assertThrows(ApiConnectionException.class, events::hasNext);
    }
  }

  @Test
  void pendingResponseCreateCannotBeHiddenByPreviousCompletion() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    try (RealtimeSession rt = connect("qwen3.8-omni-flash-realtime")) {
      socket.awaitOpen();
      socket.send("{\"type\":\"response.created\",\"response\":{\"id\":\"r1\"}}");
      socket.send(
          "{\"type\":\"response.done\",\"response\":{\"id\":\"r1\",\"status\":\"completed\"}}");
      Iterator<JsonNode> events = rt.events().iterator();
      events.next();
      events.next();
      rt.sendEvent(MAPPER.createObjectNode().put("type", "response.create"));
      assertEquals("response.create", socket.nextText().path("type").asText());
      socket.socket.get().close(1000, "unacknowledged");
      assertThrows(ApiConnectionException.class, events::hasNext);
    }
  }

  @Test
  void omni38FinishAckCannotHideUnfinishedResponse() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    try (RealtimeSession rt = connect("qwen3.8-omni-flash-realtime")) {
      socket.awaitOpen();
      rt.createResponse();
      socket.nextText();
      socket.send("{\"type\":\"response.created\",\"response\":{\"id\":\"r1\"}}");
      Iterator<JsonNode> events = rt.events().iterator();
      events.next();
      sendFinish(rt);
      assertThrows(ApiConnectionException.class, events::hasNext);
    }
  }

  @Test
  void omni38CloseAfterResponseDoneIsCleanEof() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    socket.replyToFinish = false;
    try (RealtimeSession rt = connect("qwen3.8-omni-flash-realtime")) {
      socket.awaitOpen();
      rt.createResponse();
      socket.nextText();
      socket.send("{\"type\":\"response.created\",\"response\":{\"id\":\"r1\"}}");
      socket.send(
          "{\"type\":\"response.done\",\"response\":{\"id\":\"r1\",\"status\":\"completed\"}}");
      Iterator<JsonNode> events = rt.events().iterator();
      assertEquals("response.created", events.next().path("type").asText());
      assertEquals("response.done", events.next().path("type").asText());
      socket.socket.get().close(1000, "finished without ack");
      assertFalse(events.hasNext());
    }
  }

  @Test
  void omniFinishRejectsNewWorkWhilePendingResponseStillDrains() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    socket.replyToFinish = false;
    try (RealtimeSession rt = connect("qwen3.8-omni-flash-realtime")) {
      socket.awaitOpen();
      rt.createResponse();
      socket.nextText();
      sendFinish(rt);
      assertEquals("session.finish", socket.nextText().path("type").asText());
      org.junit.jupiter.api.Assertions.assertAll(
          () -> assertThrows(SdkException.class, rt::createResponse),
          () -> assertThrows(SdkException.class, () -> rt.appendAudio(new byte[] {1, 2})),
          () -> assertThrows(SdkException.class, rt::commit),
          () ->
              assertThrows(
                  SdkException.class,
                  () -> rt.sendEvent(MAPPER.createObjectNode().put("type", "response.create"))));
      assertTrue(socket.texts.isEmpty(), "new work escaped after session.finish");
      socket.send("{\"type\":\"response.created\",\"response\":{\"id\":\"pending\"}}");
      socket.send("{\"type\":\"response.done\",\"response\":{\"id\":\"pending\"}}");
      Iterator<JsonNode> events = rt.events().iterator();
      assertEquals("response.created", events.next().path("type").asText());
      assertEquals("response.done", events.next().path("type").asText());
      sendFinish(rt);
      rt.close();
      assertTrue(socket.closed.await(5, TimeUnit.SECONDS));
      assertTrue(socket.texts.isEmpty(), "repeated completion sent session.finish twice");
    }
  }

  @Test
  void omniFinishedWithoutAckNeedsFreshHandshakeForNextSession() throws Exception {
    RealtimeServerSocket first = enqueueUpgrade();
    first.replyToFinish = false;
    try (RealtimeSession rt = connect("qwen3.8-omni-flash-realtime")) {
      first.awaitOpen();
      sendFinish(rt);
      assertEquals("session.finish", first.nextText().path("type").asText());
      rt.connect();
      assertThrows(SdkException.class, rt::createResponse);
      rt.close();
      assertTrue(first.closed.await(5, TimeUnit.SECONDS));
      RealtimeServerSocket second = enqueueUpgrade();
      rt.connect();
      second.awaitOpen();
      second.send("{\"type\":\"session.created\",\"session\":{\"id\":\"fresh\"}}");
      assertEquals("fresh", rt.events().iterator().next().path("session").path("id").asText());
      rt.createResponse();
      assertEquals("response.create", second.nextText().path("type").asText());
      assertEquals(2, server.getRequestCount());
      assertTrue(first.texts.isEmpty());
    }
  }

  @Test
  void legacyFinishStillRequiresAckAfterResponseDone() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    socket.replyToFinish = false;
    try (RealtimeSession rt = connect("qwen3-omni-flash-realtime")) {
      socket.awaitOpen();
      socket.send("{\"type\":\"response.done\",\"response\":{\"id\":\"r1\"}}");
      Iterator<JsonNode> events = rt.events().iterator();
      events.next();
      sendFinish(rt);
      socket.nextText();
      socket.socket.get().close(1000, "missing ack");
      assertThrows(ApiConnectionException.class, events::hasNext);
    }
  }

  @Test
  void sessionFinishedEndsIterationWithoutWaitingForSocketClose() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    try (RealtimeSession rt = connect("qwen3.8-livetranslate-flash-realtime")) {
      socket.awaitOpen();
      rt.endSession(Duration.ofSeconds(1));
      Iterator<JsonNode> events = rt.events().iterator();
      assertEquals("session.finished", events.next().path("type").asText());
      assertTimeoutPreemptively(Duration.ofSeconds(1), () -> assertFalse(events.hasNext()));
    }
  }

  @Test
  void eventReceiveHonorsTimeout() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    try (RealtimeSession rt =
        client
            .audio()
            .realtime()
            .connect(
                RealtimeParams.builder().model("qwen3.8-omni-flash-realtime").build(),
                RequestOptions.builder().timeout(Duration.ofMillis(300)).build())) {
      socket.awaitOpen();
      Iterator<JsonNode> events = rt.events().iterator();
      assertTimeoutPreemptively(
          Duration.ofSeconds(2), () -> assertThrows(ApiTimeoutException.class, events::hasNext));
    }
  }

  @Test
  void oldIteratorCannotConsumeReconnectedEvents() throws Exception {
    RealtimeServerSocket first = enqueueUpgrade();
    try (RealtimeSession rt = connect("qwen3.8-omni-flash-realtime")) {
      first.awaitOpen();
      Iterator<JsonNode> old = rt.events().iterator();
      first.send("{\"type\":\"session.created\",\"session\":{\"id\":\"old\"}}");
      assertTrue(old.hasNext());
      rt.close();
      RealtimeServerSocket second = enqueueUpgrade();
      rt.connect();
      second.awaitOpen();
      second.send("{\"type\":\"session.created\",\"session\":{\"id\":\"fresh\"}}");
      Iterator<JsonNode> current = rt.events().iterator();
      assertFalse(old.hasNext());
      assertThrows(java.util.NoSuchElementException.class, old::next);
      assertEquals("fresh", current.next().path("session").path("id").asText());
    }
  }

  @Test
  void rejectedResponseCreateDoesNotLeavePendingCompletion() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    socket.replyToFinish = false;
    try (RealtimeSession rt = connect("qwen3.8-omni-flash-realtime")) {
      socket.awaitOpen();
      rt.createResponse();
      String rejected = socket.nextText().path("event_id").asText();
      socket.send(
          "{\"type\":\"error\",\"error\":{\"type\":\"invalid_request_error\","
              + "\"code\":\"InvalidParameter\",\"message\":\"rejected\",\"event_id\":\""
              + rejected
              + "\"}}");
      Iterator<JsonNode> events = rt.events().iterator();
      assertEquals("error", events.next().path("type").asText());
      sendFinish(rt);
      assertEquals("session.finish", socket.nextText().path("type").asText());
      socket.socket.get().close(1000, "finished");
      assertFalse(events.hasNext());
    }
  }

  @Test
  void unrelatedRequestErrorDoesNotClearPendingResponse() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    try (RealtimeSession rt = connect("qwen3.8-omni-flash-realtime")) {
      socket.awaitOpen();
      rt.createResponse();
      socket.nextText();
      socket.send(
          "{\"type\":\"error\",\"error\":{\"type\":\"invalid_request_error\","
              + "\"code\":\"InvalidParameter\",\"message\":\"rejected\",\"event_id\":\"unrelated\"}}");
      Iterator<JsonNode> events = rt.events().iterator();
      assertEquals("error", events.next().path("type").asText());
      socket.socket.get().close(1000, "truncated");
      assertThrows(ApiConnectionException.class, events::hasNext);
    }
  }

  @Test
  void emptyPeerCloseIsAcknowledgedWithoutHidingEarlyDisconnect() throws Exception {
    RealtimeServerSocket peer = enqueueUpgrade();
    try (RealtimeSession rt = connect("qwen3.8-omni-flash-realtime")) {
      peer.awaitOpen();
      Field socketField = RealtimeSession.class.getDeclaredField("socket");
      socketField.setAccessible(true);
      WebSocket ws = (WebSocket) socketField.get(rt);
      assertDoesNotThrow(() -> listener(rt).onClosing(ws, 1005, ""));
      assertTrue(peer.closed.await(1, TimeUnit.SECONDS), "empty close was not acknowledged");
      assertEquals(Integer.valueOf(1000), peer.closeCode.get());
      assertThrows(ApiConnectionException.class, rt.events().iterator()::hasNext);
    }
  }

  @Test
  void staleEmptyPeerCloseCannotAffectReconnectedSession() throws Exception {
    RealtimeServerSocket first = enqueueUpgrade();
    try (RealtimeSession rt = connect("qwen3.8-omni-flash-realtime")) {
      first.awaitOpen();
      WebSocketListener stale = listener(rt);
      Field socketField = RealtimeSession.class.getDeclaredField("socket");
      socketField.setAccessible(true);
      WebSocket oldSocket = (WebSocket) socketField.get(rt);
      rt.close();
      RealtimeServerSocket second = enqueueUpgrade();
      rt.connect();
      second.awaitOpen();
      assertDoesNotThrow(() -> stale.onClosing(oldSocket, 1005, ""));
      second.send("{\"type\":\"session.created\",\"session\":{\"id\":\"fresh\"}}");
      assertEquals("fresh", rt.events().iterator().next().path("session").path("id").asText());
      rt.createResponse();
      assertEquals("response.create", second.nextText().path("type").asText());
    }
  }

  @Test
  void remoteCloseCompletesWebSocketHandshake() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    try (RealtimeSession rt = connect("qwen3.8-omni-flash-realtime")) {
      socket.awaitOpen();
      socket.send("{\"type\":\"response.done\",\"response\":{\"id\":\"r1\"}}");
      Iterator<JsonNode> events = rt.events().iterator();
      events.next();
      socket.socket.get().close(1000, "finished");
      assertFalse(events.hasNext());
      assertTrue(socket.closed.await(1, TimeUnit.SECONDS), "close handshake was not acknowledged");
    }
  }

  @Test
  void omni38FinishWithUnconsumedVadResponseFailsOnClose() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    socket.replyToFinish = false;
    try (RealtimeSession rt = connect("qwen3.8-omni-flash-realtime")) {
      socket.awaitOpen();
      listener(rt)
          .onMessage(
              socket.socket.get(),
              "{\"type\":\"response.created\",\"response\":{\"id\":\"vad-1\"}}");
      assertEquals("vad-1", rt.getLastResponseId());
      Iterator<JsonNode> events = rt.events().iterator();
      assertEquals("response.created", events.next().path("type").asText());
      sendFinish(rt);
      socket.socket.get().close(1000, "unfinished");
      assertThrows(ApiConnectionException.class, events::hasNext);
    }
  }

  @Test
  void concurrentReceiverCompletionReleasesEndSessionPromptly() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    socket.replyToFinish = false;
    try (RealtimeSession rt = connect("qwen3.8-livetranslate-flash-realtime")) {
      socket.awaitOpen();
      WebSocketListener listener = listener(rt);
      listener.onMessage(
          socket.socket.get(), "{\"type\":\"response.created\",\"response\":{\"id\":\"r1\"}}");
      Iterator<JsonNode> events = rt.events().iterator();
      events.next();
      AtomicReference<JsonNode> received = new AtomicReference<>();
      AtomicReference<Throwable> failure = new AtomicReference<>();
      CountDownLatch finished = new CountDownLatch(1);
      Thread receiver =
          new Thread(
              () -> {
                try {
                  received.set(events.next());
                } catch (Throwable e) {
                  failure.set(e);
                }
              });
      Thread finisher =
          new Thread(
              () -> {
                try {
                  rt.endSession(Duration.ofSeconds(5));
                } catch (Throwable e) {
                  failure.set(e);
                } finally {
                  finished.countDown();
                }
              });
      try {
        receiver.start();
        awaitCondition(() -> receiver.getState() == Thread.State.TIMED_WAITING);
        finisher.start();
        assertEquals("session.finish", socket.nextText().path("type").asText());
        awaitCondition(() -> finisher.getState() == Thread.State.TIMED_WAITING);
        listener.onMessage(socket.socket.get(), "{\"type\":\"session.finished\"}");
        assertTrue(
            finished.await(1, TimeUnit.SECONDS), "completion must not wait for another frame");
        receiver.join(1000);
        assertNull(failure.get());
        assertNotNull(received.get());
        assertEquals("session.finished", received.get().path("type").asText());
      } finally {
        receiver.interrupt();
        finisher.interrupt();
        receiver.join(2000);
        finisher.join(2000);
      }
    }
  }

  @Test
  void duplicateCloseCallbacksDoNotOverflowSingleSlotQueue() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    try (RealtimeSession rt =
        client
            .audio()
            .realtime()
            .connect(
                RealtimeParams.builder().model("qwen3.8-omni-flash-realtime").build(),
                RequestOptions.builder().wsQueueCapacity(1).build())) {
      socket.awaitOpen();
      WebSocketListener listener = listener(rt);
      listener.onMessage(
          socket.socket.get(), "{\"type\":\"response.done\",\"response\":{\"id\":\"r1\"}}");
      Iterator<JsonNode> events = rt.events().iterator();
      events.next();
      Field field = RealtimeSession.class.getDeclaredField("socket");
      field.setAccessible(true);
      WebSocket webSocket = (WebSocket) field.get(rt);
      listener.onClosing(webSocket, 1000, "finished");
      listener.onClosed(webSocket, 1000, "finished");
      assertFalse(events.hasNext());
    }
  }

  @Test
  void queuedVadCompletionCannotAcknowledgeLaterResponseCreate() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    socket.replyToFinish = false;
    try (RealtimeSession rt = connect("qwen3.8-omni-flash-realtime")) {
      socket.awaitOpen();
      WebSocketListener inbound = listener(rt);
      inbound.onMessage(
          socket.socket.get(), "{\"type\":\"response.created\",\"response\":{\"id\":\"old-vad\"}}");
      inbound.onMessage(
          socket.socket.get(), "{\"type\":\"response.done\",\"response\":{\"id\":\"old-vad\"}}");
      rt.createResponse();
      socket.nextText();
      sendFinish(rt);
      Iterator<JsonNode> events = rt.events().iterator();
      assertEquals("response.created", events.next().path("type").asText());
      assertEquals("response.done", events.next().path("type").asText());
      socket.socket.get().close(1000, "pending create unacknowledged");
      assertThrows(ApiConnectionException.class, events::hasNext);
    }
  }

  @Test
  void idleReceiverDoesNotDelayAlreadyCompleteFinish() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    socket.replyToFinish = false;
    try (RealtimeSession rt = connect("qwen3.8-omni-flash-realtime")) {
      socket.awaitOpen();
      Iterator<JsonNode> events = rt.events().iterator();
      AtomicReference<Throwable> failure = new AtomicReference<>();
      Thread receiver =
          new Thread(
              () -> {
                try {
                  assertFalse(events.hasNext());
                } catch (Throwable e) {
                  failure.set(e);
                }
              });
      try {
        receiver.start();
        awaitCondition(() -> receiver.getState() == Thread.State.TIMED_WAITING);
        sendFinish(rt);
        rt.close();
        receiver.join(1000);
        assertFalse(receiver.isAlive());
        assertNull(failure.get());
      } finally {
        rt.close();
        receiver.interrupt();
        receiver.join(2000);
      }
    }
  }

  @Test
  void finishCannotBypassBufferCapacity() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    socket.replyToFinish = false;
    try (RealtimeSession rt =
        client
            .audio()
            .realtime()
            .connect(
                RealtimeParams.builder().model("qwen3.8-omni-flash-realtime").build(),
                RequestOptions.builder().wsQueueCapacity(2).build())) {
      socket.awaitOpen();
      WebSocketListener inbound = listener(rt);
      rt.createResponse();
      socket.nextText();
      sendFinish(rt);
      inbound.onMessage(
          socket.socket.get(), "{\"type\":\"response.created\",\"response\":{\"id\":\"r1\"}}");
      inbound.onMessage(
          socket.socket.get(), "{\"type\":\"response.audio.delta\",\"delta\":\"AQ==\"}");
      inbound.onMessage(
          socket.socket.get(), "{\"type\":\"response.audio.delta\",\"delta\":\"Ag==\"}");
      SdkException error = assertThrows(SdkException.class, () -> rt.events().iterator().hasNext());
      assertEquals("sdk.ws.QueueCapacityExceeded", error.getCode());
    }
  }

  @Test
  void closePreservesBufferedRealtimeEventsForDraining() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    try (RealtimeSession rt = connect("qwen3.8-omni-flash-realtime")) {
      socket.awaitOpen();
      listener(rt)
          .onMessage(socket.socket.get(), "{\"type\":\"response.audio.delta\",\"delta\":\"AQ==\"}");
      assertTrue(rt.events().iterator().hasNext());
      rt.close();
      Field buffered = RealtimeSession.class.getDeclaredField("delivered");
      buffered.setAccessible(true);
      assertFalse(((java.util.Collection<?>) buffered.get(rt)).isEmpty());
    }
  }

  @Test
  void liveTranslate38KeepsExplicitOutputModalitiesIncludingNull() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    try (RealtimeSession rt = connect("qwen3.8-livetranslate-flash-realtime")) {
      socket.awaitOpen();
      rt.updateSession(
          UpdateSessionParams.builder()
              .modalities(Arrays.asList("text", "audio"))
              .parameters(
                  Collections.singletonMap("output_modalities", Collections.singletonList("text")))
              .build());
      assertEquals(
          MAPPER.readTree("{\"output_modalities\":[\"text\"]}"), socket.nextText().path("session"));
      rt.updateSession(
          UpdateSessionParams.builder()
              .modalities(Arrays.asList("text", "audio"))
              .parameters(Collections.singletonMap("output_modalities", null))
              .build());
      assertEquals(
          MAPPER.readTree("{\"output_modalities\":null}"), socket.nextText().path("session"));
    }
  }

  @Test
  void localCloseCannotCompletePendingResponseSuccessfully() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    socket.replyToFinish = false;
    try (RealtimeSession rt = connect("qwen3.8-livetranslate-flash-realtime")) {
      socket.awaitOpen();
      rt.createResponse();
      socket.nextText();
      AtomicReference<Throwable> failure = new AtomicReference<>();
      CountDownLatch finished = new CountDownLatch(1);
      Thread finisher =
          new Thread(
              () -> {
                try {
                  rt.endSession(Duration.ofSeconds(5));
                } catch (Throwable e) {
                  failure.set(e);
                } finally {
                  finished.countDown();
                }
              });
      try {
        finisher.start();
        assertEquals("session.finish", socket.nextText().path("type").asText());
        rt.close();
        assertTrue(finished.await(1, TimeUnit.SECONDS));
        assertTrue(
            failure.get() instanceof ApiConnectionException,
            "local close was reported as successful completion: " + failure.get());
      } finally {
        rt.close();
        finisher.interrupt();
        finisher.join(2000);
      }
    }
  }

  @Test
  void concurrentOmniSessionsEachOpenFreshSocketAndPreserveInjectedClient() throws Exception {
    int concurrency = 8;
    int sessions = concurrency * 5;
    java.util.concurrent.CyclicBarrier ready = new java.util.concurrent.CyclicBarrier(concurrency);
    CountDownLatch closed = new CountDownLatch(sessions);
    AtomicReference<Throwable> peerFailure = new AtomicReference<>();
    java.util.Set<String> sessionIds = java.util.concurrent.ConcurrentHashMap.newKeySet();
    java.util.concurrent.atomic.AtomicInteger finished =
        new java.util.concurrent.atomic.AtomicInteger();
    for (int i = 0; i < sessions; i++) {
      final String sessionId = "session-" + i;
      server.enqueue(
          new MockResponse()
              .withWebSocketUpgrade(
                  new WebSocketListener() {
                    private boolean responseCreated;
                    private boolean sessionFinished;

                    @Override
                    public void onOpen(WebSocket webSocket, Response response) {
                      webSocket.send(
                          "{\"type\":\"session.created\",\"session\":{\"id\":\""
                              + sessionId
                              + "\"}}");
                    }

                    @Override
                    public void onMessage(WebSocket webSocket, String text) {
                      try {
                        JsonNode request = MAPPER.readTree(text);
                        assertFalse(sessionFinished, "a finished Omni socket was reused");
                        String type = request.path("type").asText();
                        if ("response.create".equals(type)) {
                          assertFalse(responseCreated, "independent sessions shared a socket");
                          responseCreated = true;
                          String id = request.path("event_id").asText();
                          webSocket.send(
                              "{\"type\":\"response.created\",\"response\":{\"id\":\""
                                  + id
                                  + "\"}}");
                          webSocket.send(
                              "{\"type\":\"response.done\",\"response\":{\"id\":\"" + id + "\"}}");
                        } else {
                          assertEquals("session.finish", type);
                          assertTrue(responseCreated);
                          sessionFinished = true;
                          finished.incrementAndGet();
                        }
                      } catch (Throwable error) {
                        peerFailure.compareAndSet(null, error);
                        webSocket.close(1011, "invalid protocol");
                      }
                    }

                    @Override
                    public void onClosing(WebSocket webSocket, int code, String reason) {
                      webSocket.close(code, reason);
                    }

                    @Override
                    public void onClosed(WebSocket webSocket, int code, String reason) {
                      if (code != 1000 || !sessionFinished) {
                        peerFailure.compareAndSet(
                            null, new AssertionError("session did not finish cleanly"));
                      }
                      closed.countDown();
                    }

                    @Override
                    public void onFailure(WebSocket webSocket, Throwable error, Response response) {
                      peerFailure.compareAndSet(null, error);
                    }
                  }));
    }
    okhttp3.OkHttpClient injected = new okhttp3.OkHttpClient();
    java.util.concurrent.ExecutorService workers =
        java.util.concurrent.Executors.newFixedThreadPool(concurrency);
    List<java.util.concurrent.Future<?>> results = new ArrayList<>();
    try {
      try (DashScopeClient owner =
              DashScopeClient.builder()
                  .apiKey("test-key")
                  .baseUrl(server.url("/").toString())
                  .wsBaseUrl(server.url("/api-ws/v1/inference").toString())
                  .httpClient(injected)
                  .build();
          DashScopeClient derived =
              owner.withOptions(ClientOptions.builder().timeout(Duration.ofSeconds(5)).build())) {
        for (int i = 0; i < concurrency; i++) {
          final int worker = i;
          results.add(
              workers.submit(
                  () -> {
                    for (int round = 0; round < 5; round++) {
                      try (RealtimeSession rt =
                          derived
                              .audio()
                              .realtime()
                              .connect(
                                  RealtimeParams.builder()
                                      .model("qwen3.8-omni-flash-realtime")
                                      .build(),
                                  RequestOptions.builder().wsQueueCapacity(4).build())) {
                        Iterator<JsonNode> events = rt.events().iterator();
                        JsonNode createdSession = events.next();
                        assertEquals("session.created", createdSession.path("type").asText());
                        assertTrue(
                            sessionIds.add(createdSession.path("session").path("id").asText()));
                        ready.await(5, TimeUnit.SECONDS);
                        String responseId = "worker-" + worker + "-round-" + round;
                        rt.sendEvent(
                            MAPPER
                                .createObjectNode()
                                .put("type", "response.create")
                                .put("event_id", responseId));
                        sendFinish(rt);
                        JsonNode created = events.next();
                        JsonNode done = events.next();
                        assertEquals("response.created", created.path("type").asText());
                        assertEquals("response.done", done.path("type").asText());
                        assertEquals(responseId, created.path("response").path("id").asText());
                        assertEquals(responseId, done.path("response").path("id").asText());
                      }
                    }
                    return null;
                  }));
        }
        for (java.util.concurrent.Future<?> result : results) {
          result.get(20, TimeUnit.SECONDS);
        }
        assertTrue(closed.await(5, TimeUnit.SECONDS), "some session sockets remained open");
        assertNull(peerFailure.get());
        assertEquals(sessions, finished.get());
        assertEquals(sessions, sessionIds.size());
        assertEquals(
            sessions, server.getRequestCount(), "each Omni session needs its own handshake");
      }
      assertFalse(injected.dispatcher().executorService().isShutdown());
      server.enqueue(new MockResponse().setBody("still usable"));
      try (Response response =
          injected.newCall(new Request.Builder().url(server.url("/health")).build()).execute()) {
        assertEquals("still usable", response.body().string());
      }
    } finally {
      for (java.util.concurrent.Future<?> result : results) {
        result.cancel(true);
      }
      workers.shutdownNow();
      assertTrue(workers.awaitTermination(5, TimeUnit.SECONDS));
      injected.dispatcher().executorService().shutdown();
      injected.connectionPool().evictAll();
    }
  }

  @Test
  void omniConversationSupportsMultipleResponsesBeforeOneFinish() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    socket.replyToFinish = false;
    try (RealtimeSession rt = connect("qwen3.8-omni-flash-realtime")) {
      socket.awaitOpen();
      Iterator<JsonNode> events = rt.events().iterator();
      for (int round = 0; round < 3; round++) {
        rt.createResponse();
        String id = socket.nextText().path("event_id").asText();
        socket.send("{\"type\":\"response.created\",\"response\":{\"id\":\"" + id + "\"}}");
        socket.send("{\"type\":\"response.done\",\"response\":{\"id\":\"" + id + "\"}}");
        assertEquals(id, events.next().path("response").path("id").asText());
        assertEquals(id, events.next().path("response").path("id").asText());
      }
      sendFinish(rt);
      assertEquals("session.finish", socket.nextText().path("type").asText());
      assertThrows(SdkException.class, rt::createResponse);
      assertEquals(1, server.getRequestCount());
    }
  }

  @Test
  void blockedSenderCannotSendOldWorkOnReconnectedOmniSocket() throws Exception {
    RealtimeServerSocket first = enqueueUpgrade();
    try (RealtimeSession rt = connect("qwen3.8-omni-flash-realtime")) {
      first.awaitOpen();
      Field lockField = RealtimeSession.class.getDeclaredField("sendLock");
      lockField.setAccessible(true);
      Object sendLock = lockField.get(rt);
      AtomicReference<Throwable> failure = new AtomicReference<>();
      Thread sender =
          new Thread(
              () -> {
                try {
                  rt.createResponse();
                } catch (Throwable error) {
                  failure.set(error);
                }
              });
      try {
        RealtimeServerSocket second;
        synchronized (sendLock) {
          sender.start();
          awaitCondition(() -> sender.getState() == Thread.State.BLOCKED);
          rt.close();
          second = enqueueUpgrade();
          rt.connect();
          second.awaitOpen();
        }
        sender.join(2000);
        assertFalse(sender.isAlive());
        assertTrue(failure.get() instanceof ApiConnectionException, String.valueOf(failure.get()));
        rt.createResponse();
        assertEquals("response.create", second.nextText().path("type").asText());
        assertTrue(second.texts.isEmpty());
        assertTrue(first.texts.isEmpty());
        assertEquals(2, server.getRequestCount());
      } finally {
        rt.close();
        sender.interrupt();
        sender.join(2000);
      }
    }
  }

  private static WebSocketListener listener(RealtimeSession rt) throws Exception {
    Constructor<?> constructor =
        Class.forName(RealtimeSession.class.getName() + "$Listener")
            .getDeclaredConstructor(RealtimeSession.class, int.class);
    constructor.setAccessible(true);
    return (WebSocketListener) constructor.newInstance(rt, 1);
  }

  private static void awaitCondition(BooleanSupplier condition) {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
    while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
      Thread.yield();
    }
    assertTrue(condition.getAsBoolean(), "timed out waiting for receiver synchronization");
  }

  private RealtimeSession connect(String model) {
    return client.audio().realtime().connect(RealtimeParams.builder().model(model).build());
  }

  private DashScopeClient shortTimeoutClient() {
    return DashScopeClient.builder()
        .apiKey("test-key")
        .baseUrl(server.url("/").toString())
        .timeout(Duration.ofMillis(100))
        .maxRetries(0)
        .build();
  }

  // Omni dialects no longer expose endSession; the raw escape hatch still drives the finish
  // lifecycle (finishRequested gating, pending-response tracking, close-branch ack rules).
  private static void sendFinish(RealtimeSession rt) {
    rt.sendEvent(MAPPER.createObjectNode().put("type", "session.finish"));
  }

  @Test
  void closeThenReconnectDropsStaleGenerationEvents() throws Exception {
    RealtimeServerSocket first = enqueueUpgrade();
    RealtimeSession rt =
        client
            .audio()
            .realtime()
            .connect(RealtimeParams.builder().model("qwen3-omni-flash-realtime").build());
    first.awaitOpen();
    WebSocketListener staleListener = listener(rt);
    rt.close();

    RealtimeServerSocket second = enqueueUpgrade();
    rt.connect();
    second.awaitOpen();

    staleListener.onMessage(
        first.socket.get(), "{\"type\":\"session.created\",\"session\":{\"id\":\"stale\"}}");
    second.send("{\"type\":\"session.created\",\"session\":{\"id\":\"fresh\"}}");

    Iterator<JsonNode> it = rt.events().iterator();
    assertTrue(it.hasNext());
    assertEquals("fresh", it.next().get("session").get("id").asText());
    assertEquals("fresh", rt.getSessionId());
    rt.close();
  }

  @Test
  void lateErrorAfterSessionFinishedIsDeliveredToPullStream() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    socket.replyToFinish = false;
    try (RealtimeSession rt = connect("qwen3.8-livetranslate-flash-realtime")) {
      socket.awaitOpen();
      rt.endSessionAsync();
      socket.send("{\"type\":\"session.finished\",\"session\":{\"id\":\"s-1\"}}");
      Thread.sleep(80);
      socket.send(
          "{\"type\":\"error\",\"error\":{\"type\":\"invalid_request_error\","
              + "\"code\":\"data_inspection_failed\",\"message\":\"blocked\"}}");
      Thread.sleep(80);
      socket.socket.get().close(1000, "bye");
      List<String> types = new ArrayList<>();
      for (JsonNode event : rt.events()) {
        types.add(event.path("type").asText());
      }
      assertEquals(Arrays.asList("session.finished", "error"), types);
    }
  }

  @Test
  void lateErrorAfterSessionFinishedIsDeliveredToListener() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    socket.replyToFinish = false;
    RealtimeSession rt =
        client
            .audio()
            .realtime()
            .createSession(
                RealtimeParams.builder().model("qwen3.8-livetranslate-flash-realtime").build());
    List<String> types = Collections.synchronizedList(new ArrayList<>());
    CountDownLatch complete = new CountDownLatch(1);
    AtomicReference<Throwable> failure = new AtomicReference<>();
    rt.setListener(
        new RealtimeListener() {
          @Override
          public void onEvent(RealtimeEvent event) {
            types.add(event.getWireType());
          }

          @Override
          public void onComplete() {
            complete.countDown();
          }

          @Override
          public void onError(Throwable error) {
            failure.set(error);
            complete.countDown();
          }
        });
    try {
      rt.connect();
      socket.awaitOpen();
      rt.endSessionAsync();
      socket.send("{\"type\":\"session.finished\",\"session\":{\"id\":\"s-1\"}}");
      Thread.sleep(80);
      socket.send(
          "{\"type\":\"error\",\"error\":{\"type\":\"invalid_request_error\","
              + "\"code\":\"data_inspection_failed\",\"message\":\"blocked\"}}");
      Thread.sleep(80);
      socket.socket.get().close(1000, "bye");
      assertTrue(complete.await(5, TimeUnit.SECONDS), "listener never completed");
      assertNull(failure.get());
      assertEquals(Arrays.asList("session.finished", "error"), types);
    } finally {
      rt.forceClose();
    }
  }

  @Test
  void sessionFinishedEndsPullStreamDespiteShortReceiveTimeout() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    try (DashScopeClient shortTimeoutClient = shortTimeoutClient();
        RealtimeSession rt =
            shortTimeoutClient
                .audio()
                .realtime()
                .connect(
                    RealtimeParams.builder()
                        .model("qwen3.8-livetranslate-flash-realtime")
                        .build())) {
      socket.awaitOpen();
      listener(rt)
          .onMessage(
              socket.socket.get(), "{\"type\":\"session.finished\",\"session\":{\"id\":\"s-1\"}}");
      Iterator<JsonNode> events = rt.events().iterator();
      assertEquals("session.finished", events.next().path("type").asText());
      assertTimeoutPreemptively(
          Duration.ofSeconds(2), () -> assertFalse(assertDoesNotThrow(() -> events.hasNext())));
    }
  }

  @Test
  void sessionFinishedCompletesListenerDespiteShortReceiveTimeout() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    try (DashScopeClient shortTimeoutClient = shortTimeoutClient();
        RealtimeSession rt =
            shortTimeoutClient
                .audio()
                .realtime()
                .createSession(
                    RealtimeParams.builder()
                        .model("qwen3.8-livetranslate-flash-realtime")
                        .build())) {
      List<String> types = Collections.synchronizedList(new ArrayList<>());
      AtomicReference<Throwable> failure = new AtomicReference<>();
      AtomicInteger completions = new AtomicInteger();
      rt.setListener(
          new RealtimeListener() {
            @Override
            public void onEvent(RealtimeEvent event) {
              types.add(event.getWireType());
            }

            @Override
            public void onComplete() {
              completions.incrementAndGet();
            }

            @Override
            public void onError(Throwable error) {
              failure.set(error);
            }
          });
      rt.connect();
      socket.awaitOpen();
      listener(rt)
          .onMessage(
              socket.socket.get(), "{\"type\":\"session.finished\",\"session\":{\"id\":\"s-1\"}}");
      assertTrue(rt.awaitCompletion(Duration.ofSeconds(2)), "listener did not finish");
      assertNull(failure.get());
      assertEquals(1, completions.get());
      assertEquals(Collections.singletonList("session.finished"), types);
    }
  }

  @Test
  void lateErrorAfterSessionFinishedReachesPullDespiteShortReceiveTimeout() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    ScheduledExecutorService trailing = Executors.newSingleThreadScheduledExecutor();
    try (DashScopeClient shortTimeoutClient = shortTimeoutClient();
        RealtimeSession rt =
            shortTimeoutClient
                .audio()
                .realtime()
                .connect(
                    RealtimeParams.builder()
                        .model("qwen3.8-livetranslate-flash-realtime")
                        .build())) {
      socket.awaitOpen();
      WebSocketListener inbound = listener(rt);
      inbound.onMessage(
          socket.socket.get(), "{\"type\":\"session.finished\",\"session\":{\"id\":\"s-1\"}}");
      Iterator<JsonNode> events = rt.events().iterator();
      assertEquals("session.finished", events.next().path("type").asText());
      ScheduledFuture<?> sent =
          trailing.schedule(
              () ->
                  inbound.onMessage(
                      socket.socket.get(),
                      "{\"type\":\"error\",\"error\":{\"type\":\"invalid_request_error\","
                          + "\"code\":\"data_inspection_failed\",\"message\":\"blocked\"}}"),
              200,
              TimeUnit.MILLISECONDS);
      assertTimeoutPreemptively(
          Duration.ofSeconds(2),
          () -> {
            JsonNode error = assertDoesNotThrow(() -> events.next());
            assertEquals("error", error.path("type").asText());
            assertEquals("data_inspection_failed", error.path("error").path("code").asText());
            assertFalse(assertDoesNotThrow(() -> events.hasNext()));
          });
      sent.get(2, TimeUnit.SECONDS);
    } finally {
      trailing.shutdownNow();
    }
  }

  @Test
  void lateErrorAfterSessionFinishedReachesListenerDespiteShortReceiveTimeout() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    ScheduledExecutorService trailing = Executors.newSingleThreadScheduledExecutor();
    try (DashScopeClient shortTimeoutClient = shortTimeoutClient();
        RealtimeSession rt =
            shortTimeoutClient
                .audio()
                .realtime()
                .createSession(
                    RealtimeParams.builder()
                        .model("qwen3.8-livetranslate-flash-realtime")
                        .build())) {
      List<String> types = Collections.synchronizedList(new ArrayList<>());
      AtomicReference<Throwable> failure = new AtomicReference<>();
      AtomicInteger completions = new AtomicInteger();
      rt.setListener(
          new RealtimeListener() {
            @Override
            public void onEvent(RealtimeEvent event) {
              types.add(event.getWireType());
            }

            @Override
            public void onComplete() {
              completions.incrementAndGet();
            }

            @Override
            public void onError(Throwable error) {
              failure.set(error);
            }
          });
      rt.connect();
      socket.awaitOpen();
      WebSocketListener inbound = listener(rt);
      inbound.onMessage(
          socket.socket.get(), "{\"type\":\"session.finished\",\"session\":{\"id\":\"s-1\"}}");
      ScheduledFuture<?> sent =
          trailing.schedule(
              () ->
                  inbound.onMessage(
                      socket.socket.get(),
                      "{\"type\":\"error\",\"error\":{\"type\":\"invalid_request_error\","
                          + "\"code\":\"data_inspection_failed\",\"message\":\"blocked\"}}"),
              200,
              TimeUnit.MILLISECONDS);
      assertTrue(rt.awaitCompletion(Duration.ofSeconds(2)), "listener did not finish");
      sent.get(2, TimeUnit.SECONDS);
      assertNull(failure.get());
      assertEquals(1, completions.get());
      assertEquals(Arrays.asList("session.finished", "error"), types);
    } finally {
      trailing.shutdownNow();
    }
  }

  @Test
  void duplicateSessionFinishedDoesNotExtendDrainGrace() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    ScheduledExecutorService duplicates = Executors.newSingleThreadScheduledExecutor();
    try (RealtimeSession rt = connect("qwen3.8-livetranslate-flash-realtime")) {
      socket.awaitOpen();
      WebSocketListener inbound = listener(rt);
      inbound.onMessage(
          socket.socket.get(), "{\"type\":\"session.finished\",\"session\":{\"id\":\"s-1\"}}");
      Iterator<JsonNode> events = rt.events().iterator();
      assertEquals("session.finished", events.next().path("type").asText());
      duplicates.scheduleAtFixedRate(
          () ->
              inbound.onMessage(
                  socket.socket.get(),
                  "{\"type\":\"session.finished\",\"session\":{\"id\":\"s-1\"}}"),
          0,
          25,
          TimeUnit.MILLISECONDS);
      assertTimeoutPreemptively(Duration.ofSeconds(2), () -> assertFalse(events.hasNext()));
    } finally {
      duplicates.shutdownNow();
    }
  }

  @Test
  void duplicateSessionFinishedDoesNotOverflowSingleSlotQueue() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    try (RealtimeSession rt =
        client
            .audio()
            .realtime()
            .connect(
                RealtimeParams.builder().model("qwen3.8-livetranslate-flash-realtime").build(),
                RequestOptions.builder().wsQueueCapacity(1).build())) {
      socket.awaitOpen();
      WebSocketListener inbound = listener(rt);
      inbound.onMessage(
          socket.socket.get(), "{\"type\":\"session.finished\",\"session\":{\"id\":\"s-1\"}}");
      inbound.onMessage(
          socket.socket.get(), "{\"type\":\"session.finished\",\"session\":{\"id\":\"s-1\"}}");
      Iterator<JsonNode> events = rt.events().iterator();
      JsonNode finished = assertDoesNotThrow(() -> events.next());
      assertEquals("session.finished", finished.path("type").asText());
      assertTimeoutPreemptively(Duration.ofSeconds(2), () -> assertFalse(events.hasNext()));
    }
  }

  @Test
  void endSessionStillTimesOutBeforeSessionFinished() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    socket.replyToFinish = false;
    try (RealtimeSession rt = connect("qwen3.8-livetranslate-flash-realtime")) {
      socket.awaitOpen();
      assertTimeoutPreemptively(
          Duration.ofSeconds(2),
          () ->
              assertThrows(ApiTimeoutException.class, () -> rt.endSession(Duration.ofMillis(100))));
      assertEquals("session.finish", socket.nextText().path("type").asText());
    }
  }

  @Test
  void completionGraceEndsStreamEvenIfServerStaysOpen() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    socket.replyToFinish = false;
    try (RealtimeSession rt = connect("qwen3.8-livetranslate-flash-realtime")) {
      socket.awaitOpen();
      rt.endSessionAsync();
      socket.send("{\"type\":\"session.finished\",\"session\":{\"id\":\"s-1\"}}");
      Iterator<JsonNode> events = rt.events().iterator();
      assertEquals("session.finished", events.next().path("type").asText());
      assertTimeoutPreemptively(Duration.ofSeconds(3), () -> assertFalse(events.hasNext()));
    }
  }

  @Test
  void closeDrainsBufferedEventsInsteadOfDroppingThem() throws Exception {
    RealtimeServerSocket socket = enqueueUpgrade();
    try (RealtimeSession rt = connect("qwen3.8-omni-flash-realtime")) {
      socket.awaitOpen();
      WebSocketListener inbound = listener(rt);
      inbound.onMessage(
          socket.socket.get(), "{\"type\":\"response.audio.delta\",\"delta\":\"AQ==\"}");
      inbound.onMessage(
          socket.socket.get(), "{\"type\":\"response.audio.delta\",\"delta\":\"Ag==\"}");
      rt.close();
      List<String> deltas = new ArrayList<>();
      for (JsonNode event : rt.events()) {
        deltas.add(event.path("delta").asText());
      }
      assertEquals(Arrays.asList("AQ==", "Ag=="), deltas);
    }
  }

  @Test
  void omniDialectsRejectEndSession() throws Exception {
    for (String model : Arrays.asList("qwen3-omni-flash-realtime", "qwen3.8-omni-flash-realtime")) {
      RealtimeServerSocket socket = enqueueUpgrade();
      try (RealtimeSession rt = connect(model)) {
        socket.awaitOpen();
        assertThrows(UnsupportedOperationException.class, rt::endSession);
        assertThrows(UnsupportedOperationException.class, rt::endSessionAsync);
        assertThrows(
            UnsupportedOperationException.class, () -> rt.endSession(Duration.ofSeconds(1)));
      }
    }
  }
}
