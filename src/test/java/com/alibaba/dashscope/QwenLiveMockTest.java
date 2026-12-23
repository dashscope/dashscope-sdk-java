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
import com.alibaba.dashscope.errors.ApiStatusException;
import com.alibaba.dashscope.errors.ApiTimeoutException;
import com.alibaba.dashscope.errors.PermissionDeniedException;
import com.alibaba.dashscope.errors.SdkException;
import com.alibaba.dashscope.resources.audio.QwenLiveListener;
import com.alibaba.dashscope.resources.audio.QwenLiveSession;
import com.alibaba.dashscope.transport.ws.WsConnectionInfo;
import com.alibaba.dashscope.types.audio.QwenLiveDelegation;
import com.alibaba.dashscope.types.audio.QwenLiveDelegationType;
import com.alibaba.dashscope.types.audio.QwenLiveEvent;
import com.alibaba.dashscope.types.audio.QwenLiveParams;
import com.alibaba.dashscope.types.audio.QwenLiveResponsesConfig;
import com.alibaba.dashscope.types.audio.QwenLiveSessionConfig;
import com.alibaba.dashscope.types.audio.QwenLiveTurnDetection;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import okhttp3.Dispatcher;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

/** MockWebServer tests for {@code audio.live} (Qwen Live session protocol). */
@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class QwenLiveMockTest {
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
            .timeout(Duration.ofSeconds(5))
            .maxRetries(0)
            .build();
  }

  @AfterEach
  void tearDown() throws IOException {
    client.close();
    server.shutdown();
  }

  private static final class LiveServerSocket extends WebSocketListener {
    final CountDownLatch opened = new CountDownLatch(1);
    final CountDownLatch closing = new CountDownLatch(1);
    final CountDownLatch terminated = new CountDownLatch(1);
    final AtomicReference<WebSocket> socket = new AtomicReference<>();
    final AtomicReference<Integer> closeCode = new AtomicReference<>();
    final BlockingQueue<JsonNode> texts = new LinkedBlockingQueue<>();
    volatile boolean closeOnClientClose = true;
    volatile boolean acknowledgeClientClose = true;
    volatile long closeAckDelayMs;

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
        if (closeOnClientClose && "session.close".equals(frame.path("type").asText())) {
          String ack = "{\"type\":\"session.closed\",\"reason\":\"close_requested\"}";
          if (closeAckDelayMs > 0) {
            // Production answers session.close asynchronously; an immediate client WS close
            // handshake tears the transport down before the confirmation is delivered.
            new Thread(
                    () -> {
                      try {
                        Thread.sleep(closeAckDelayMs);
                        webSocket.send(ack);
                      } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                      }
                    })
                .start();
          } else {
            webSocket.send(ack);
          }
        }
      } catch (IOException e) {
        throw new RuntimeException(e);
      }
    }

    @Override
    public void onClosing(WebSocket webSocket, int code, String reason) {
      closeCode.set(code);
      closing.countDown();
      if (acknowledgeClientClose) {
        webSocket.close(code, reason);
      }
    }

    @Override
    public void onClosed(WebSocket webSocket, int code, String reason) {
      terminated.countDown();
    }

    @Override
    public void onFailure(WebSocket webSocket, Throwable error, okhttp3.Response response) {
      terminated.countDown();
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

  private LiveServerSocket enqueueUpgrade() {
    LiveServerSocket listener = new LiveServerSocket();
    server.enqueue(new MockResponse().withWebSocketUpgrade(listener));
    return listener;
  }

  private QwenLiveSession connect(LiveServerSocket socket) throws InterruptedException {
    QwenLiveSession session =
        client
            .audio()
            .live()
            .connect(
                QwenLiveParams.builder().url(server.url("/api-ws/v1/realtime").toString()).build());
    socket.awaitOpen();
    return session;
  }

  @Test
  void connectAppendsModelQueryAndWorkspaceEndToEnd() throws Exception {
    LiveServerSocket socket = enqueueUpgrade();
    try (QwenLiveSession session = connect(socket)) {
      RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
      assertNotNull(request);
      assertEquals("/api-ws/v1/realtime?model=qwen-audio-3.1-live", request.getPath());
      assertNotNull(request.getHeader("Authorization"));
      socket.send("{\"type\":\"session.created\",\"session\":{\"id\":\"live-1\"}}");
      JsonNode created = session.events().iterator().next();
      assertEquals("session.created", created.path("type").asText());
      assertEquals("live-1", session.getSessionId());
    }
  }

  private static Stream<Arguments> workspaceHeaders() {
    return Stream.of(
        Arguments.of("client-ws", null, "params-ws", null, "params-ws"),
        Arguments.of("client-ws", "request-ws", "params-ws", null, "params-ws"),
        Arguments.of("client-ws", "request-ws", null, null, "request-ws"),
        Arguments.of("client-ws", null, null, null, "client-ws"),
        Arguments.of("client-ws", "request-ws", "", null, "request-ws"),
        Arguments.of("client-ws", "request-ws", " \t", null, "request-ws"),
        Arguments.of("client-ws", "", null, null, "client-ws"),
        Arguments.of("client-ws", " \t", null, null, "client-ws"),
        Arguments.of(null, null, "params-ws", null, "params-ws"),
        Arguments.of(null, "request-ws", null, null, "request-ws"),
        Arguments.of(null, null, null, null, null),
        Arguments.of("client-ws", "request-ws", "params-ws", "header-ws", "header-ws"));
  }

  @ParameterizedTest
  @MethodSource("workspaceHeaders")
  void workspaceHeaderFollowsParamsRequestAndClientPriority(
      String clientWorkspace,
      String requestWorkspace,
      String paramsWorkspace,
      String headerWorkspace,
      String expectedWorkspace)
      throws Exception {
    LiveServerSocket peer = enqueueUpgrade();
    RequestOptions.Builder options = RequestOptions.builder().workspace(requestWorkspace);
    if (headerWorkspace != null) {
      options.header("X-DashScope-WorkSpace", headerWorkspace);
    }
    try (DashScopeClient sdk =
            DashScopeClient.builder()
                .apiKey("test-key")
                .workspace(clientWorkspace)
                .wsBaseUrl(server.url("/api-ws/v1/realtime").toString())
                .maxRetries(0)
                .build();
        QwenLiveSession session =
            sdk.audio()
                .live()
                .connect(
                    QwenLiveParams.builder().workspaceId(paramsWorkspace).build(),
                    options.build())) {
      peer.awaitOpen();
      RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
      assertNotNull(request);
      assertEquals(expectedWorkspace, request.getHeader("X-DashScope-WorkSpace"));
      assertEquals("/api-ws/v1/realtime?model=qwen-audio-3.1-live", request.getPath());
    }
  }

  @Test
  void successfulUpgradeInvokesOnConnectedOnceWithConnectionMetadata() throws Exception {
    LiveServerSocket peer = new LiveServerSocket();
    server.enqueue(
        new MockResponse()
            .withWebSocketUpgrade(peer)
            .setHeader("x-request-id", "live-upgrade-request"));
    CountDownLatch notified = new CountDownLatch(1);
    AtomicInteger calls = new AtomicInteger();
    AtomicReference<WsConnectionInfo> connection = new AtomicReference<>();
    RequestOptions options =
        RequestOptions.builder()
            .onConnected(
                info -> {
                  calls.incrementAndGet();
                  connection.set(info);
                  notified.countDown();
                })
            .build();
    try (QwenLiveSession session =
        client
            .audio()
            .live()
            .connect(
                QwenLiveParams.builder().url(server.url("/live?fixture=local").toString()).build(),
                options)) {
      peer.awaitOpen();
      assertTrue(notified.await(2, TimeUnit.SECONDS), "onConnected never arrived after upgrade");
      WsConnectionInfo info = connection.get();
      assertNotNull(info);
      assertEquals(101, info.getStatusCode());
      assertEquals("live-upgrade-request", info.getRequestId());
      assertEquals("ws://localhost:" + server.getPort() + "/live", info.getUrl());
      assertNotNull(info.getConnectionId());
      assertFalse(info.getConnectionId().isEmpty());
      assertNotNull(info.getHandshakeDuration());
      assertFalse(info.getHandshakeDuration().isNegative());
      peer.send("{\"type\":\"session.created\",\"session\":{\"id\":\"live-callback\"}}");
      peer.send("{\"type\":\"session.closed\",\"reason\":\"idle\"}");
      Iterator<JsonNode> events = session.events().iterator();
      assertEquals("session.created", events.next().path("type").asText());
      assertEquals("session.closed", events.next().path("type").asText());
      assertFalse(events.hasNext());
      assertEquals(1, calls.get());
    } finally {
      if (peer.socket.get() != null) {
        peer.socket.get().close(1000, "cleanup");
      }
    }
  }

  @Test
  void blockedOnConnectedDoesNotBlockHandshakeOrEventConsumption() throws Exception {
    LiveServerSocket peer = enqueueUpgrade();
    CountDownLatch entered = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    CountDownLatch exited = new CountDownLatch(1);
    RequestOptions options =
        RequestOptions.builder()
            .timeout(Duration.ofSeconds(5))
            .onConnected(
                info -> {
                  entered.countDown();
                  try {
                    release.await(10, TimeUnit.SECONDS);
                  } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                  } finally {
                    exited.countDown();
                  }
                })
            .build();
    ExecutorService executor = Executors.newSingleThreadExecutor();
    AtomicReference<QwenLiveSession> connected = new AtomicReference<>();
    Future<QwenLiveSession> handshake =
        executor.submit(
            () -> {
              QwenLiveSession session =
                  client
                      .audio()
                      .live()
                      .connect(
                          QwenLiveParams.builder().url(server.url("/live").toString()).build(),
                          options);
              connected.set(session);
              return session;
            });
    try {
      assertTrue(entered.await(2, TimeUnit.SECONDS), "onConnected never entered");
      QwenLiveSession session = handshake.get(2, TimeUnit.SECONDS);
      peer.awaitOpen();
      peer.send("{\"type\":\"session.created\",\"session\":{\"id\":\"live-blocked\"}}");
      Future<JsonNode> event = executor.submit(() -> session.events().iterator().next());
      assertEquals("session.created", event.get(2, TimeUnit.SECONDS).path("type").asText());
      assertEquals("live-blocked", session.getSessionId());
      assertEquals(1L, release.getCount());
      assertEquals(1L, exited.getCount(), "callback did not remain blocked");
    } finally {
      release.countDown();
      handshake.cancel(true);
      executor.shutdownNow();
      try {
        assertTrue(executor.awaitTermination(2, TimeUnit.SECONDS), "test executor did not stop");
        if (entered.getCount() == 0) {
          assertTrue(exited.await(2, TimeUnit.SECONDS), "callback did not stop");
        }
      } finally {
        if (connected.get() != null) {
          connected.get().close();
        }
        if (peer.socket.get() != null) {
          peer.socket.get().close(1000, "cleanup");
        }
      }
    }
  }

  @Test
  void failedUpgradeDoesNotInvokeOnConnected() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(403).setBody("Forbidden"));
    CountDownLatch notified = new CountDownLatch(1);
    AtomicInteger calls = new AtomicInteger();
    RequestOptions options =
        RequestOptions.builder()
            .timeout(Duration.ofSeconds(5))
            .onConnected(
                info -> {
                  calls.incrementAndGet();
                  notified.countDown();
                })
            .build();
    assertThrows(
        PermissionDeniedException.class,
        () -> {
          try (QwenLiveSession ignored =
              client
                  .audio()
                  .live()
                  .connect(
                      QwenLiveParams.builder().url(server.url("/live").toString()).build(),
                      options)) {
            // Unexpected successful sessions must still close.
          }
        });
    assertFalse(notified.await(1, TimeUnit.SECONDS), "failed upgrade invoked onConnected");
    assertEquals(0, calls.get());
  }

  @Test
  void onConnectedExceptionDoesNotBreakSession() throws Exception {
    LiveServerSocket peer = enqueueUpgrade();
    CountDownLatch entered = new CountDownLatch(1);
    RequestOptions options =
        RequestOptions.builder()
            .onConnected(
                info -> {
                  entered.countDown();
                  throw new IllegalStateException("fabricated callback failure");
                })
            .build();
    try (QwenLiveSession session =
        client
            .audio()
            .live()
            .connect(
                QwenLiveParams.builder().url(server.url("/live").toString()).build(), options)) {
      peer.awaitOpen();
      assertTrue(entered.await(2, TimeUnit.SECONDS), "onConnected never entered");
      session.createResponse();
      assertEquals("response.create", peer.nextText().path("type").asText());
      peer.send("{\"type\":\"session.created\",\"session\":{\"id\":\"live-throwing\"}}");
      peer.send("{\"type\":\"session.closed\",\"reason\":\"idle\"}");
      Iterator<JsonNode> events = session.events().iterator();
      assertEquals("session.created", events.next().path("type").asText());
      assertEquals("session.closed", events.next().path("type").asText());
      assertFalse(events.hasNext());
      assertTrue(session.awaitClosed(Duration.ZERO));
    } finally {
      if (peer.socket.get() != null) {
        peer.socket.get().close(1000, "cleanup");
      }
    }
  }

  @Test
  void duplicateAndClosedUpgradeNotificationsDoNotRepeatOnConnected() throws Exception {
    LiveServerSocket peer = enqueueUpgrade();
    CountDownLatch first = new CountDownLatch(1);
    CountDownLatch repeated = new CountDownLatch(1);
    AtomicInteger calls = new AtomicInteger();
    RequestOptions options =
        RequestOptions.builder()
            .onConnected(
                info -> {
                  if (calls.incrementAndGet() == 1) {
                    first.countDown();
                  } else {
                    repeated.countDown();
                  }
                })
            .build();
    try (QwenLiveSession session =
        client
            .audio()
            .live()
            .connect(
                QwenLiveParams.builder().url(server.url("/live").toString()).build(), options)) {
      peer.awaitOpen();
      assertTrue(first.await(2, TimeUnit.SECONDS), "onConnected never arrived after upgrade");
      WebSocket ws = clientSocket(session);
      Response upgrade =
          new Response.Builder()
              .request(ws.request())
              .protocol(Protocol.HTTP_1_1)
              .code(101)
              .message("Switching Protocols")
              .build();
      // Existing listener fixtures let us replay a duplicate and a late, closed-attempt upgrade.
      listener(session).onOpen(ws, upgrade);
      session.close();
      Constructor<?> constructor =
          Class.forName(QwenLiveSession.class.getName() + "$Listener")
              .getDeclaredConstructor(QwenLiveSession.class);
      constructor.setAccessible(true);
      WebSocketListener late = (WebSocketListener) constructor.newInstance(session);
      late.onOpen(ws, upgrade);
      assertFalse(
          repeated.await(1, TimeUnit.SECONDS), "duplicate or closed upgrade notified again");
      assertEquals(1, calls.get());
    } finally {
      if (peer.socket.get() != null) {
        peer.socket.get().close(1000, "cleanup");
      }
    }
  }

  @Test
  void successfulOnOpenCannotAcquirePumpLockBeforeSocketRegistration() throws Exception {
    LiveServerSocket peer = enqueueUpgrade();
    CountDownLatch creationPaused = new CountDownLatch(1);
    CountDownLatch releaseCreation = new CountDownLatch(1);
    CountDownLatch responseReceived = new CountDownLatch(1);
    CountDownLatch callbackFinished = new CountDownLatch(1);
    AtomicReference<QwenLiveSession> connecting = new AtomicReference<>();
    AtomicReference<Thread> callbackThread = new AtomicReference<>();
    AtomicReference<Integer> responseCode = new AtomicReference<>();
    // OkHttp 4.12 schedules the real upgrade inside newWebSocket(). Pause its return, not the
    // network work, so the successful callback must contend with socket publication.
    ThreadPoolExecutor executor =
        new ThreadPoolExecutor(
            1, 1, 0, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<Runnable>()) {
          @Override
          public void execute(Runnable task) {
            try {
              Object callback = field(task, "responseCallback");
              Object realSocket = field(callback, "this$0");
              connecting.set((QwenLiveSession) field(field(realSocket, "listener"), "this$0"));
              super.execute(
                  () -> {
                    callbackThread.set(Thread.currentThread());
                    try {
                      task.run();
                    } finally {
                      callbackFinished.countDown();
                    }
                  });
              creationPaused.countDown();
              assertTrue(
                  releaseCreation.await(10, TimeUnit.SECONDS), "creation barrier not released");
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
              throw new AssertionError(e);
            } catch (Exception e) {
              throw new AssertionError(e);
            }
          }
        };
    OkHttpClient http =
        new OkHttpClient.Builder()
            .dispatcher(new Dispatcher(executor))
            .addInterceptor(
                chain -> {
                  okhttp3.Response response = chain.proceed(chain.request());
                  responseCode.set(response.code());
                  responseReceived.countDown();
                  return response;
                })
            .build();
    AtomicReference<QwenLiveSession> connected = new AtomicReference<>();
    AtomicReference<Throwable> failure = new AtomicReference<>();
    CountDownLatch finished = new CountDownLatch(1);
    try (DashScopeClient injected =
        DashScopeClient.builder()
            .apiKey("test-key")
            .httpClient(http)
            .timeout(Duration.ofSeconds(5))
            .build()) {
      Thread connector =
          new Thread(
              () -> {
                try {
                  connected.set(
                      injected
                          .audio()
                          .live()
                          .connect(
                              QwenLiveParams.builder().url(server.url("/live").toString()).build(),
                              RequestOptions.builder().timeout(Duration.ofSeconds(5)).build()));
                } catch (Throwable error) {
                  failure.set(error);
                } finally {
                  finished.countDown();
                }
              });
      try {
        connector.start();
        assertTrue(creationPaused.await(5, TimeUnit.SECONDS), "newWebSocket was not paused");
        assertTrue(responseReceived.await(5, TimeUnit.SECONDS), "upgrade response never arrived");
        assertEquals(Integer.valueOf(101), responseCode.get());
        Object pumpLock = field(connecting.get(), "pumpLock");
        assertNull(clientSocket(connecting.get()), "socket registered before creation returned");
        ThreadInfo blocked = null;
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (callbackFinished.getCount() != 0 && System.nanoTime() < deadline) {
          ThreadInfo info =
              ManagementFactory.getThreadMXBean().getThreadInfo(callbackThread.get().getId(), 1);
          if (info != null
              && info.getThreadState() == Thread.State.BLOCKED
              && info.getLockInfo() != null
              && info.getLockInfo().getIdentityHashCode() == System.identityHashCode(pumpLock)
              && info.getStackTrace().length > 0
              && "onOpen".equals(info.getStackTrace()[0].getMethodName())
              && (QwenLiveSession.class.getName() + "$Listener")
                  .equals(info.getStackTrace()[0].getClassName())) {
            blocked = info;
            break;
          }
          Thread.yield();
        }
        assertNotNull(blocked, "onOpen acquired pumpLock before socket registration");
        assertEquals(connector.getId(), blocked.getLockOwnerId());
        releaseCreation.countDown();
        assertTrue(finished.await(2, TimeUnit.SECONDS), "handshake await held pumpLock");
        assertNull(failure.get());
        assertNotNull(connected.get());
        peer.awaitOpen();
        connected.get().createResponse();
        assertEquals("response.create", peer.nextText().path("type").asText());
      } finally {
        releaseCreation.countDown();
        connector.interrupt();
        connector.join(2000);
        assertFalse(connector.isAlive());
        if (connecting.get() != null) {
          connecting.get().close();
        }
      }
    } finally {
      if (peer.socket.get() != null) {
        peer.socket.get().close(1000, "cleanup");
      }
      http.connectionPool().evictAll();
      executor.shutdownNow();
      assertTrue(executor.awaitTermination(2, TimeUnit.SECONDS));
    }
  }

  @Test
  void updateSessionSerializesDelegationTurnDetectionAndFlatFormats() throws Exception {
    LiveServerSocket socket = enqueueUpgrade();
    try (QwenLiveSession session = connect(socket)) {
      Map<String, Object> params = new LinkedHashMap<>();
      params.put("custom_flag", "x");
      params.put("transport", Collections.singletonMap("type", "websocket"));
      session.updateSession(
          QwenLiveSessionConfig.builder()
              .model("qwen-audio-4.0-realtime-preview")
              .instructions("用简洁中文回答")
              .inputAudioFormat("pcm")
              .outputAudioFormat("pcm")
              .modalities(Arrays.asList("text", "audio"))
              .turnDetection(QwenLiveTurnDetection.builder().type("duplex").build())
              .delegation(
                  QwenLiveDelegation.builder()
                      .type(QwenLiveDelegationType.RESPONSES)
                      .responses(
                          QwenLiveResponsesConfig.builder()
                              .model("qwen4-max")
                              .instructions("直接回答")
                              .tools(Collections.emptyList())
                              .build())
                      .build())
              .parameters(params)
              .build());

      JsonNode frame = socket.nextText();
      assertEquals("session.update", frame.path("type").asText());
      assertTrue(frame.path("event_id").asText().startsWith("event_"));
      JsonNode config = frame.path("session");
      assertEquals("qwen-audio-4.0-realtime-preview", config.path("model").asText());
      assertEquals("用简洁中文回答", config.path("instructions").asText());
      assertEquals("pcm", config.path("input_audio_format").asText());
      assertEquals("text", config.path("modalities").get(0).asText());
      assertEquals("x", config.path("custom_flag").asText());
      assertEquals("duplex", config.path("turn_detection").path("type").asText());
      assertEquals("responses", config.path("delegation").path("type").asText());
      assertEquals("qwen4-max", config.path("delegation").path("responses").path("model").asText());
      assertTrue(config.path("delegation").path("responses").path("tools").isArray());
      assertTrue(config.path("context").isMissingNode());
      assertEquals("websocket", config.path("transport").path("type").asText());
    }
  }

  @Test
  void turnDetectionOmittedWhenUnset() throws Exception {
    LiveServerSocket socket = enqueueUpgrade();
    try (QwenLiveSession session = connect(socket)) {
      session.updateSession(
          QwenLiveSessionConfig.builder()
              .model("qwen-audio-3.1-realtime-flash")
              .delegation(QwenLiveDelegation.builder().type(QwenLiveDelegationType.CLIENT).build())
              .build());
      JsonNode config = socket.nextText().path("session");
      assertTrue(config.path("turn_detection").isMissingNode());
    }
  }

  @Test
  void responsesInstructionsAreOptionalAndOmitted() throws Exception {
    LiveServerSocket socket = enqueueUpgrade();
    try (QwenLiveSession session = connect(socket)) {
      QwenLiveResponsesConfig responses =
          QwenLiveResponsesConfig.builder().model("qwen4-max").build();
      assertNull(responses.getInstructions());
      session.updateSession(
          QwenLiveSessionConfig.builder()
              .model("qwen-audio-4.0-realtime-preview")
              .delegation(
                  QwenLiveDelegation.builder()
                      .type(QwenLiveDelegationType.RESPONSES)
                      .responses(responses)
                      .build())
              .build());
      JsonNode node = socket.nextText().path("session").path("delegation").path("responses");
      assertEquals("qwen4-max", node.path("model").asText());
      assertTrue(node.path("instructions").isMissingNode());
    }
  }

  @Test
  void transportOmittedUnlessPassedThroughParameters() throws Exception {
    LiveServerSocket socket = enqueueUpgrade();
    try (QwenLiveSession session = connect(socket)) {
      session.updateSession(
          QwenLiveSessionConfig.builder()
              .model("qwen-audio-4.0-realtime-preview")
              .delegation(QwenLiveDelegation.builder().type(QwenLiveDelegationType.CLIENT).build())
              .build());
      assertTrue(socket.nextText().path("session").path("transport").isMissingNode());
    }
  }

  @Test
  void delegationTypesMatchProductionProtocol() {
    assertEquals(2, QwenLiveDelegationType.values().length);
    assertEquals("client", QwenLiveDelegationType.CLIENT.getWireValue());
    assertEquals("responses", QwenLiveDelegationType.RESPONSES.getWireValue());
  }

  @Test
  void typedSendsUseQwenLiveEventNames() throws Exception {
    LiveServerSocket socket = enqueueUpgrade();
    try (QwenLiveSession session = connect(socket)) {
      byte[] audio = new byte[] {1, 2, 3};
      session.appendAudio(audio);
      JsonNode append = socket.nextText();
      assertEquals("session.input_audio.append", append.path("type").asText());
      assertArrayEquals(audio, Base64.getDecoder().decode(append.path("audio").asText()));

      session.appendAudioBase64("AQID");
      assertEquals("AQID", socket.nextText().path("audio").asText());

      session.muteInputAudio();
      assertEquals("session.input_audio.mute", socket.nextText().path("type").asText());
      session.unmuteInputAudio();
      assertEquals("session.input_audio.unmute", socket.nextText().path("type").asText());

      session.appendInstruction("dlg-1", "稍等");
      JsonNode instruction = socket.nextText();
      assertEquals("session.instruction.append", instruction.path("type").asText());
      assertEquals("dlg-1", instruction.path("delegation_id").asText());
      assertEquals("稍等", instruction.path("content").asText());

      session.appendThinking("dlg-1", "思考");
      assertEquals("session.thinking.append", socket.nextText().path("type").asText());
      session.appendCommentary("dlg-1", "旁白");
      assertEquals("session.commentary.append", socket.nextText().path("type").asText());

      ObjectNode item = MAPPER.createObjectNode();
      item.put("type", "message");
      item.put("role", "user");
      session.createItem(item);
      JsonNode createItem = socket.nextText();
      assertEquals("session.item.create", createItem.path("type").asText());
      assertEquals("message", createItem.path("item").path("type").asText());

      session.createResponse();
      assertEquals("response.create", socket.nextText().path("type").asText());
    }
  }

  @Test
  void closeSendsSessionCloseFrameBeforeSocketClose() throws Exception {
    LiveServerSocket socket = enqueueUpgrade();
    QwenLiveSession session = connect(socket);
    session.close();
    JsonNode frame = socket.nextText();
    assertEquals("session.close", frame.path("type").asText());
    assertFalse(frame.path("event_id").asText().isEmpty());
    assertTrue(session.awaitClosed(Duration.ofSeconds(5)));
    assertEquals("close_requested", session.getCloseReason());
    assertTrue(session.isClosed());
  }

  @Test
  void closeWaitsForDelayedSessionClosedBeforeWsCloseHandshake() throws Exception {
    LiveServerSocket socket = enqueueUpgrade();
    socket.closeAckDelayMs = 200;
    QwenLiveSession session = connect(socket);
    session.close();
    JsonNode frame = socket.nextText();
    assertEquals("session.close", frame.path("type").asText());
    assertTrue(session.awaitClosed(Duration.ofSeconds(5)));
    assertEquals("close_requested", session.getCloseReason());
    assertTrue(socket.closing.await(1, TimeUnit.SECONDS));
  }

  @Test
  void appendOverloadsCarryTimelineTaskIdAndCommentaryForms() throws Exception {
    LiveServerSocket socket = enqueueUpgrade();
    try (QwenLiveSession session = connect(socket)) {
      session.appendThinking("dlg-1", "思考", 1000L, 1500L);
      JsonNode thinking = socket.nextText();
      assertEquals(1000L, thinking.path("start_ms").asLong());
      assertEquals(1500L, thinking.path("end_ms").asLong());

      session.appendInstruction("dlg-1", "task-1", "补充", 1000L, 1500L);
      JsonNode instruction = socket.nextText();
      assertEquals("task-1", instruction.path("task_id").asText());
      assertEquals(1000L, instruction.path("start_ms").asLong());

      session.appendInstruction("dlg-1", "补充", 1000L, 1500L);
      assertTrue(socket.nextText().path("task_id").isMissingNode());

      session.appendCommentary("用户文本");
      JsonNode userText = socket.nextText();
      assertTrue(userText.path("delegation_id").isMissingNode());
      assertEquals("用户文本", userText.path("content").asText());

      ObjectNode error = MAPPER.createObjectNode();
      error.put("code", "tool_failed");
      session.appendCommentary("dlg-1", null, error, 1000L, 1500L);
      JsonNode failed = socket.nextText();
      assertEquals("tool_failed", failed.path("error").path("code").asText());
      assertTrue(failed.path("content").isMissingNode());

      assertThrows(
          IllegalArgumentException.class, () -> session.appendThinking("dlg-1", "x", 1000L, null));
      assertThrows(
          IllegalArgumentException.class, () -> session.appendThinking("dlg-1", "x", null, 1000L));
      assertThrows(
          IllegalArgumentException.class, () -> session.appendThinking("dlg-1", "x", -1L, 1000L));
      assertThrows(
          IllegalArgumentException.class, () -> session.appendThinking("dlg-1", "x", 2000L, 1000L));
      assertThrows(
          IllegalArgumentException.class,
          () -> session.appendCommentary(null, null, null, null, null));
      assertThrows(IllegalArgumentException.class, () -> session.appendCommentary(" ", "x"));
    }
  }

  @Test
  void responseItemAndConfiguredResponseUseBackendFrames() throws Exception {
    LiveServerSocket socket = enqueueUpgrade();
    try (QwenLiveSession session = connect(socket)) {
      ObjectNode item = MAPPER.createObjectNode();
      item.put("type", "function_call_output");
      item.put("call_id", "call-1");
      item.put("output", "{}");
      session.createResponseItem(item);
      JsonNode frame = socket.nextText();
      assertEquals("response.item.create", frame.path("type").asText());
      assertEquals("call-1", frame.path("item").path("call_id").asText());

      ObjectNode response = MAPPER.createObjectNode();
      response.put("instructions", "后台提示");
      session.createResponse(response);
      JsonNode create = socket.nextText();
      assertEquals("response.create", create.path("type").asText());
      assertEquals("后台提示", create.path("response").path("instructions").asText());
      assertThrows(IllegalArgumentException.class, () -> session.createResponse(null));
      assertThrows(IllegalArgumentException.class, () -> session.createResponseItem(null));
    }
  }

  @Test
  void eventsEndOnSessionClosedAndExposeCloseReason() throws Exception {
    LiveServerSocket socket = enqueueUpgrade();
    try (QwenLiveSession session = connect(socket)) {
      socket.send(
          "{\"type\":\"session.output_audio.delta\",\"audio\":\""
              + Base64.getEncoder().encodeToString(new byte[] {1, 2})
              + "\"}");
      socket.send("{\"type\":\"session.closed\",\"reason\":\"idle\"}");
      int count = 0;
      for (JsonNode event : session.events()) {
        count++;
        assertNotNull(event);
      }
      assertEquals(2, count);
      assertEquals("idle", session.getCloseReason());
    }
  }

  @Test
  void duplicateSessionClosedCannotResumeExhaustedEvents() throws Exception {
    LiveServerSocket peer = enqueueUpgrade();
    try (QwenLiveSession session = connect(peer)) {
      WebSocket ws = clientSocket(session);
      peer.send("{\"type\":\"session.closed\",\"reason\":\"idle\"}");
      Iterator<JsonNode> events = session.events().iterator();
      assertEquals("session.closed", events.next().path("type").asText());
      assertFalse(events.hasNext());
      listener(session).onMessage(ws, "{\"type\":\"session.closed\",\"reason\":\"duplicate\"}");
      assertTrue(session.awaitClosed(Duration.ZERO));
      assertEquals("duplicate", session.getCloseReason());
      assertFalse(events.hasNext(), "duplicate confirmation resumed the exhausted stream");
      assertThrows(java.util.NoSuchElementException.class, events::next);
      listener(session).onMessage(ws, "{\"type\":\"session.closed\",\"reason\":\"third\"}");
      assertEquals("third", session.getCloseReason());
      assertFalse(events.hasNext());
    }
  }

  @Test
  void socketCloseBeforeSessionClosedFailsTheEventStream() throws Exception {
    LiveServerSocket socket = enqueueUpgrade();
    socket.closeOnClientClose = false;
    try (QwenLiveSession session = connect(socket)) {
      socket.socket.get().close(1000, "server-bye");
      Iterator<JsonNode> events = session.events().iterator();
      assertThrows(
          ApiConnectionException.class,
          () -> {
            while (events.hasNext()) {
              events.next();
            }
          });
    }
  }

  @Test
  void sendAfterCloseFails() throws Exception {
    LiveServerSocket socket = enqueueUpgrade();
    QwenLiveSession session = connect(socket);
    session.close();
    assertThrows(SdkException.class, () -> session.appendAudio(new byte[] {1}));
  }

  @Test
  void eventStreamIsSingleUse() throws Exception {
    LiveServerSocket socket = enqueueUpgrade();
    try (QwenLiveSession session = connect(socket)) {
      session.events();
      assertThrows(SdkException.class, session::events);
      assertThrows(SdkException.class, () -> session.typedEvents().iterator());
    }
  }

  @Test
  void typedEventsExposeCommonFields() throws Exception {
    LiveServerSocket socket = enqueueUpgrade();
    try (QwenLiveSession session = connect(socket)) {
      socket.send("{\"type\":\"session.created\",\"session\":{\"id\":\"live-2\"}}");
      socket.send("{\"type\":\"session.output_audio.delta\",\"audio\":\"AQID\"}");
      Iterator<QwenLiveEvent> events = session.typedEvents().iterator();
      QwenLiveEvent created = events.next();
      assertEquals(QwenLiveEvent.Type.SESSION_CREATED, created.getType());
      assertEquals("live-2", created.getSessionId());
      QwenLiveEvent audio = events.next();
      assertEquals(QwenLiveEvent.Type.OUTPUT_AUDIO_DELTA, audio.getType());
      assertArrayEquals(new byte[] {1, 2, 3}, audio.getAudio());
    }
  }

  @Test
  void muteAcksAndAppendedReceiptsMapToTypedEvents() throws Exception {
    QwenLiveEvent muted =
        QwenLiveEvent.from(
            MAPPER.readTree(
                "{\"type\":\"session.input_audio.muted\",\"event_id\":\"evt_muted\","
                    + "\"client_event_id\":\"evt_mute\"}"));
    assertEquals(QwenLiveEvent.Type.INPUT_AUDIO_MUTED, muted.getType());
    assertEquals("evt_mute", muted.getClientEventId());
    QwenLiveEvent unmuted =
        QwenLiveEvent.from(
            MAPPER.readTree(
                "{\"type\":\"session.input_audio.unmuted\",\"client_event_id\":\"evt_unmute\"}"));
    assertEquals(QwenLiveEvent.Type.INPUT_AUDIO_UNMUTED, unmuted.getType());
    assertEquals("evt_unmute", unmuted.getClientEventId());
    String[][] acks = {
      {"session.thinking.appended", "THINKING_APPENDED"},
      {"session.instructions.appended", "INSTRUCTIONS_APPENDED"},
      {"session.commentary.appended", "COMMENTARY_APPENDED"}
    };
    for (String[] ack : acks) {
      QwenLiveEvent event =
          QwenLiveEvent.from(
              MAPPER.readTree(
                  "{\"type\":\""
                      + ack[0]
                      + "\",\"start_ms\":2000,\"end_ms\":2500,"
                      + "\"client_event_id\":\"evt_client_request\"}"));
      assertEquals(QwenLiveEvent.Type.valueOf(ack[1]), event.getType());
      assertEquals(Long.valueOf(2000), event.getStartMs());
      assertEquals(Long.valueOf(2500), event.getEndMs());
      assertEquals("evt_client_request", event.getClientEventId());
    }
    QwenLiveEvent created = QwenLiveEvent.from(MAPPER.readTree("{\"type\":\"session.created\"}"));
    assertNull(created.getStartMs());
    assertNull(created.getClientEventId());
  }

  @Test
  void deltasCarryTimelineMs() throws Exception {
    QwenLiveEvent audio =
        QwenLiveEvent.from(
            MAPPER.readTree(
                "{\"type\":\"session.output_audio.delta\",\"delta\":\"AAAAAA==\","
                    + "\"start_ms\":5400,\"end_ms\":5420}"));
    assertEquals(Long.valueOf(5400), audio.getStartMs());
    assertEquals(Long.valueOf(5420), audio.getEndMs());
    QwenLiveEvent input =
        QwenLiveEvent.from(
            MAPPER.readTree(
                "{\"type\":\"session.input_transcript.delta\",\"delta\":\"x\","
                    + "\"start_ms\":1600,\"end_ms\":1600}"));
    assertEquals(Long.valueOf(1600), input.getStartMs());
    QwenLiveEvent output =
        QwenLiveEvent.from(
            MAPPER.readTree(
                "{\"type\":\"session.output_transcript.delta\",\"delta\":\"y\","
                    + "\"start_ms\":5400,\"end_ms\":5400}"));
    assertEquals(Long.valueOf(5400), output.getEndMs());
  }

  @Test
  void sessionEventAndResponseEventExposeInnerEvent() throws Exception {
    QwenLiveEvent frontend =
        QwenLiveEvent.from(
            MAPPER.readTree(
                "{\"type\":\"session.event\",\"client_event_id\":\"evt_fe\","
                    + "\"event\":{\"type\":\"response.output_item.added\","
                    + "\"item\":{\"type\":\"function_call\",\"call_id\":\"call_stock\"}}}"));
    assertEquals(QwenLiveEvent.Type.SESSION_EVENT, frontend.getType());
    assertEquals("response.output_item.added", frontend.getEvent().path("type").asText());
    assertEquals("call_stock", frontend.getEvent().path("item").path("call_id").asText());
    assertEquals("evt_fe", frontend.getClientEventId());
    QwenLiveEvent backend =
        QwenLiveEvent.from(
            MAPPER.readTree(
                "{\"type\":\"response.event\",\"delegation_id\":\"task_calc\","
                    + "\"event\":{\"type\":\"response.completed\","
                    + "\"response\":{\"usage\":{\"total_tokens\":40}}}}"));
    assertEquals(QwenLiveEvent.Type.RESPONSE_EVENT, backend.getType());
    assertEquals("response.completed", backend.getEvent().path("type").asText());
    assertEquals("task_calc", backend.getDelegationId());
    assertNull(frontend.getDelegationId());
  }

  @Test
  void usageAccessorsReadSecondsAndContextRatio() throws Exception {
    QwenLiveEvent updated =
        QwenLiveEvent.from(
            MAPPER.readTree(
                "{\"type\":\"session.usage.updated\",\"usage\":{\"seconds\":32.5},"
                    + "\"context_window\":{\"usage_ratio\":0.12}}"));
    assertEquals(Double.valueOf(32.5), updated.getUsageSeconds());
    assertEquals(Double.valueOf(0.12), updated.getContextWindowUsageRatio());
    assertNotNull(updated.getUsage());
    QwenLiveEvent closed =
        QwenLiveEvent.from(
            MAPPER.readTree(
                "{\"type\":\"session.closed\",\"reason\":\"close_requested\","
                    + "\"session\":{\"model\":\"qwen-audio-4.0-realtime-preview\"},"
                    + "\"usage\":{\"seconds\":45.8}}"));
    assertEquals(Double.valueOf(45.8), closed.getUsageSeconds());
    assertNotNull(closed.getUsage());
    assertNull(closed.getContextWindowUsageRatio());
    assertEquals("qwen-audio-4.0-realtime-preview", closed.getSessionModel());
    QwenLiveEvent created = QwenLiveEvent.from(MAPPER.readTree("{\"type\":\"session.created\"}"));
    assertNull(created.getUsageSeconds());
    assertNull(created.getUsage());
  }

  @Test
  void delegationCreatedExposesTaskFields() throws Exception {
    QwenLiveEvent delegation =
        QwenLiveEvent.from(
            MAPPER.readTree(
                "{\"type\":\"session.delegation.created\",\"offset_ms\":3600,"
                    + "\"delegation_id\":\"task_stock\",\"task_id\":\"task_stock\","
                    + "\"summary\":\"查询雨伞库存。\","
                    + "\"context\":{\"summary\":\"\",\"messages\":[{\"seq\":1,\"role\":\"user\"}],"
                    + "\"incomplete\":false,\"truncated\":false},"
                    + "\"supplements\":[{\"summary\":\"s\",\"context\":{\"messages\":[]}}],"
                    + "\"arguments\":\"{\\\"summary\\\":\\\"查询雨伞库存。\\\"}\"}"));
    assertEquals(Long.valueOf(3600), delegation.getOffsetMs());
    assertEquals("task_stock", delegation.getDelegationId());
    assertEquals("task_stock", delegation.getTaskId());
    assertEquals("查询雨伞库存。", delegation.getSummary());
    assertEquals(1, delegation.getContext().path("messages").size());
    assertFalse(delegation.getContext().path("truncated").asBoolean());
    assertEquals(1, delegation.getSupplements().size());
    assertEquals("{\"summary\":\"查询雨伞库存。\"}", delegation.getArguments());
    QwenLiveEvent created = QwenLiveEvent.from(MAPPER.readTree("{\"type\":\"session.created\"}"));
    assertNull(created.getOffsetMs());
    assertNull(created.getTaskId());
    assertNull(created.getContext());
  }

  @Test
  void sessionSnapshotsExposeModelTurnDetectionAndInference() throws Exception {
    QwenLiveEvent created =
        QwenLiveEvent.from(
            MAPPER.readTree(
                "{\"type\":\"session.created\",\"session\":{\"id\":\"sess_demo\","
                    + "\"model\":\"qwen-audio-4.0-realtime-preview\","
                    + "\"turn_detection\":{\"type\":\"server_vad\"},"
                    + "\"model_inference\":true}}"));
    assertEquals("qwen-audio-4.0-realtime-preview", created.getSessionModel());
    assertEquals("server_vad", created.getTurnDetection().path("type").asText());
    assertEquals(Boolean.TRUE, created.getModelInference());
    QwenLiveEvent updated =
        QwenLiveEvent.from(
            MAPPER.readTree(
                "{\"type\":\"session.updated\",\"session\":{"
                    + "\"model\":\"qwen-audio-3.1-realtime-flash\","
                    + "\"turn_detection\":{\"type\":\"duplex\"}}}"));
    assertEquals("qwen-audio-3.1-realtime-flash", updated.getSessionModel());
    assertEquals("duplex", updated.getTurnDetection().path("type").asText());
    assertNull(updated.getModelInference());
    assertNull(created.getArguments());
  }

  @Test
  void errorCarriesClientEventId() throws Exception {
    QwenLiveEvent error =
        QwenLiveEvent.from(
            MAPPER.readTree(
                "{\"type\":\"error\",\"event_id\":\"evt_server_error\","
                    + "\"error\":{\"type\":\"invalid_request_error\","
                    + "\"code\":\"invalid_session_configuration\",\"message\":\"m\","
                    + "\"event_id\":\"evt_update_client\"}}"));
    assertEquals("invalid_session_configuration", error.getErrorCode());
    assertEquals("evt_update_client", error.getErrorEventId());
    QwenLiveEvent created = QwenLiveEvent.from(MAPPER.readTree("{\"type\":\"session.created\"}"));
    assertNull(created.getErrorEventId());
  }

  @Test
  void awaitClosedWaitsForServerConfirmation() throws Exception {
    LiveServerSocket socket = enqueueUpgrade();
    QwenLiveSession session = connect(socket);
    session.close();
    assertTrue(session.awaitClosed(Duration.ofSeconds(5)));
    assertTrue(session.isClosed());
    assertNull(session.getSessionId());
  }

  @Test
  void forbiddenHandshakeFailsPromptlyWithPermissionDenied() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(403).setBody("Forbidden"));
    AtomicReference<Throwable> failure = new AtomicReference<>();
    CountDownLatch finished = new CountDownLatch(1);
    Thread connector =
        new Thread(
            () -> {
              try (QwenLiveSession ignored =
                  client
                      .audio()
                      .live()
                      .connect(
                          QwenLiveParams.builder().url(server.url("/live").toString()).build(),
                          RequestOptions.builder().timeout(Duration.ofSeconds(5)).build())) {
                failure.set(new AssertionError("forbidden handshake succeeded"));
              } catch (Throwable error) {
                failure.set(error);
              } finally {
                finished.countDown();
              }
            });
    try {
      connector.start();
      assertNotNull(server.takeRequest(5, TimeUnit.SECONDS));
      assertTrue(finished.await(1, TimeUnit.SECONDS), "403 did not release handshake wait");
      assertTrue(failure.get() instanceof PermissionDeniedException, String.valueOf(failure.get()));
    } finally {
      connector.interrupt();
      connector.join(2000);
      assertFalse(connector.isAlive());
    }
  }

  @Test
  void closingBeforeOpenReleasesHandshakeWait() throws Exception {
    assertEarlyCloseReleasesHandshake(true);
  }

  @Test
  void closedBeforeOpenReleasesHandshakeWait() throws Exception {
    assertEarlyCloseReleasesHandshake(false);
  }

  private void assertEarlyCloseReleasesHandshake(boolean closing) throws Exception {
    LiveServerSocket peer = enqueueUpgrade();
    peer.closeOnClientClose = false;
    try (QwenLiveSession session = connect(peer)) {
      // Exercise the close-before-onOpen ordering with a fresh, still-pending real listener.
      Constructor<?> constructor =
          Class.forName(QwenLiveSession.class.getName() + "$Listener")
              .getDeclaredConstructor(QwenLiveSession.class);
      constructor.setAccessible(true);
      WebSocketListener pending = (WebSocketListener) constructor.newInstance(session);
      WebSocket ws = clientSocket(session);
      if (closing) {
        pending.onClosing(ws, 1000, "early close");
      } else {
        pending.onClosed(ws, 1000, "early close");
      }
      CountDownLatch open = (CountDownLatch) field(pending, "openLatch");
      assertTrue(open.await(1, TimeUnit.SECONDS), "early close did not release handshake wait");
      assertTrue(field(pending, "openFailure") instanceof ApiConnectionException);
      assertTrue(session.isClosed());
      assertFalse(session.awaitClosed(Duration.ZERO));
      ws.cancel();
    } finally {
      peer.socket.get().close(1000, "cleanup");
      assertTrue(
          peer.terminated.await(1, TimeUnit.SECONDS), "server socket cleanup did not finish");
    }
  }

  @Test
  void transportCloseAfterLocalCloseWakesAwaitClosedWithoutConfirmation() throws Exception {
    LiveServerSocket peer = enqueueUpgrade();
    peer.closeOnClientClose = false;
    peer.acknowledgeClientClose = false;
    try (QwenLiveSession session = connect(peer)) {
      WebSocket ws = clientSocket(session);
      WebSocketListener inbound = listener(session);
      session.close();
      assertTrue(peer.closing.await(3, TimeUnit.SECONDS));
      assertAwaitClosedWakesOnDisconnect(session, () -> inbound.onClosed(ws, 1000, "bye"));
      assertFalse(session.events().iterator().hasNext());
      assertTrue(session.isClosed());
      assertNull(session.getCloseReason());
    } finally {
      peer.socket.get().close(1000, "cleanup");
      assertTrue(
          peer.terminated.await(1, TimeUnit.SECONDS), "server socket cleanup did not finish");
    }
  }

  @Test
  void transportFailureAfterLocalCloseWakesAwaitClosedWithoutFailingEvents() throws Exception {
    LiveServerSocket peer = enqueueUpgrade();
    peer.closeOnClientClose = false;
    peer.acknowledgeClientClose = false;
    try (QwenLiveSession session = connect(peer)) {
      WebSocket ws = clientSocket(session);
      WebSocketListener inbound = listener(session);
      session.close();
      assertTrue(peer.closing.await(3, TimeUnit.SECONDS));
      assertAwaitClosedWakesOnDisconnect(
          session, () -> inbound.onFailure(ws, new IOException("connection reset"), null));
      assertFalse(session.events().iterator().hasNext());
      assertTrue(session.isClosed());
    } finally {
      peer.socket.get().close(1000, "cleanup");
      assertTrue(
          peer.terminated.await(1, TimeUnit.SECONDS), "server socket cleanup did not finish");
    }
  }

  @Test
  void transportFailureReturnsFalsePromptlyFromAwaitClosed() throws Exception {
    LiveServerSocket peer = enqueueUpgrade();
    try (QwenLiveSession session = connect(peer)) {
      disconnectPeer();
      ApiConnectionException error =
          assertThrows(ApiConnectionException.class, session.events().iterator()::hasNext);
      assertFalse(error instanceof ApiTimeoutException, "receive timeout is not a disconnect");
      assertTrue(session.isClosed());
      assertTimeoutPreemptively(
          Duration.ofSeconds(1), () -> assertFalse(session.awaitClosed(Duration.ofSeconds(5))));
      assertTrue(session.isClosed());
    }
  }

  @Test
  void queueOverflowDisconnectsActualSocketAndPreservesCapacityError() throws Exception {
    LiveServerSocket peer = enqueueUpgrade();
    try (QwenLiveSession session =
        client
            .audio()
            .live()
            .connect(
                QwenLiveParams.builder().url(server.url("/live").toString()).build(),
                RequestOptions.builder().wsQueueCapacity(1).build())) {
      peer.awaitOpen();
      WebSocketListener inbound = listener(session);
      WebSocket ws = clientSocket(session);
      inbound.onMessage(ws, "{\"type\":\"session.output_audio.delta\",\"audio\":\"AQ==\"}");
      inbound.onMessage(ws, "{\"type\":\"session.output_audio.delta\",\"audio\":\"Ag==\"}");
      Iterator<JsonNode> events = session.events().iterator();
      SdkException error = assertThrows(SdkException.class, events::hasNext);
      assertEquals("sdk.ws.QueueCapacityExceeded", error.getCode());
      assertTrue(peer.terminated.await(1, TimeUnit.SECONDS), "overflow left the socket connected");
      inbound.onFailure(ws, new IOException("cancelled after overflow"), null);
      assertSame(error, assertThrows(SdkException.class, events::hasNext));
      assertFalse(session.awaitClosed(Duration.ZERO));
      assertLateConfirmationPreservesFailure(session, ws, events, error);
    }
  }

  @Test
  void malformedInboundJsonDisconnectsActualSocketAndPreservesParseError() throws Exception {
    LiveServerSocket peer = enqueueUpgrade();
    try (QwenLiveSession session = connect(peer)) {
      WebSocket ws = clientSocket(session);
      peer.send("not-json");
      Iterator<JsonNode> events = session.events().iterator();
      ApiStatusException error = assertThrows(ApiStatusException.class, events::hasNext);
      assertEquals("InternalServerError", error.getCode());
      assertNotNull(error.getCause());
      assertTrue(
          peer.terminated.await(1, TimeUnit.SECONDS), "parse failure left the socket connected");
      listener(session).onFailure(ws, new IOException("cancelled after parse failure"), null);
      assertSame(error, assertThrows(ApiStatusException.class, events::hasNext));
      assertFalse(session.awaitClosed(Duration.ZERO));
      assertLateConfirmationPreservesFailure(session, ws, events, error);
    }
  }

  private static void assertLateConfirmationPreservesFailure(
      QwenLiveSession session, WebSocket ws, Iterator<JsonNode> events, RuntimeException original)
      throws Exception {
    WebSocketListener inbound = listener(session);
    // Cancellation ends the real reader; inject the already-in-flight confirmation
    // deterministically.
    inbound.onMessage(ws, "{\"type\":\"session.closed\",\"reason\":\"late\"}");
    assertTrue(session.awaitClosed(Duration.ZERO));
    assertEquals("late", session.getCloseReason());
    assertTrue(session.isClosed());
    assertSame(original, assertThrows(RuntimeException.class, events::hasNext));
    assertSame(original, assertThrows(RuntimeException.class, events::next));
    inbound.onMessage(ws, "{\"type\":\"session.closed\",\"reason\":\"duplicate\"}");
    assertEquals("duplicate", session.getCloseReason());
    assertSame(original, assertThrows(RuntimeException.class, events::hasNext));
  }

  @Test
  void emptyPeerCloseRepliesWithNormalStatusAndStillReportsMissingConfirmation() throws Exception {
    LiveServerSocket peer = enqueueUpgrade();
    peer.closeOnClientClose = false;
    try (QwenLiveSession session = connect(peer)) {
      assertDoesNotThrow(() -> listener(session).onClosing(clientSocket(session), 1005, ""));
      assertTrue(peer.closing.await(1, TimeUnit.SECONDS));
      assertEquals(Integer.valueOf(1000), peer.closeCode.get());
      assertTrue(peer.terminated.await(1, TimeUnit.SECONDS), "empty close was not acknowledged");
      assertTrue(session.isClosed());
      assertFalse(session.awaitClosed(Duration.ZERO));
      assertThrows(ApiConnectionException.class, session.events().iterator()::hasNext);
    }
  }

  private void disconnectPeer() throws Exception {
    // Close the actual accepted TCP socket: MockWebServer's WebSocket has no client Call,
    // and its Streams.close() does not close the underlying socket.
    for (Object socket : ((java.util.Collection<?>) field(server, "openClientSockets")).toArray()) {
      ((java.net.Socket) socket).close();
    }
  }

  private static Object field(Object target, String name) throws Exception {
    Field field = target.getClass().getDeclaredField(name);
    field.setAccessible(true);
    return field.get(target);
  }

  private static WebSocketListener listener(QwenLiveSession session) throws Exception {
    return (WebSocketListener) field(session, "listener");
  }

  private static WebSocket clientSocket(QwenLiveSession session) throws Exception {
    return (WebSocket) field(session, "socket");
  }

  private static void assertAwaitClosedWakesOnDisconnect(QwenLiveSession session, Runnable callback)
      throws Exception {
    AtomicReference<Boolean> result = new AtomicReference<>();
    CountDownLatch finished = new CountDownLatch(1);
    Thread waiter =
        new Thread(
            () -> {
              try {
                result.set(session.awaitClosed(Duration.ofSeconds(5)));
              } finally {
                finished.countDown();
              }
            });
    try {
      waiter.start();
      long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1);
      while (waiter.getState() != Thread.State.TIMED_WAITING && System.nanoTime() < deadline) {
        Thread.yield();
      }
      assertEquals(Thread.State.TIMED_WAITING, waiter.getState());
      callback.run();
      assertTrue(finished.await(1, TimeUnit.SECONDS), "disconnect did not wake awaitClosed");
      assertEquals(Boolean.FALSE, result.get());
    } finally {
      waiter.interrupt();
      waiter.join(2000);
      assertFalse(waiter.isAlive());
    }
  }

  @Test
  void configRequiresDelegationAndResponsesShape() {
    assertThrows(
        IllegalArgumentException.class,
        () -> QwenLiveSessionConfig.builder().model("qwen-audio-realtime").build());
    assertThrows(
        IllegalArgumentException.class,
        () ->
            QwenLiveSessionConfig.builder()
                .model("qwen-audio-realtime")
                .delegation(
                    QwenLiveDelegation.builder().type(QwenLiveDelegationType.RESPONSES).build())
                .build());
    assertThrows(
        IllegalArgumentException.class,
        () ->
            QwenLiveSessionConfig.builder()
                .model("qwen-audio-realtime")
                .delegation(
                    QwenLiveDelegation.builder()
                        .type(QwenLiveDelegationType.CLIENT)
                        .responses(
                            QwenLiveResponsesConfig.builder()
                                .model("qwen3.8-max")
                                .instructions("x")
                                .build())
                        .build())
                .build());
  }

  @Test
  void sessionClosedEndsPullStreamDespiteShortReceiveTimeout() throws Exception {
    LiveServerSocket socket = enqueueUpgrade();
    try (DashScopeClient shortTimeoutClient =
            DashScopeClient.builder().apiKey("test-key").timeout(Duration.ofMillis(100)).build();
        QwenLiveSession session =
            shortTimeoutClient
                .audio()
                .live()
                .connect(QwenLiveParams.builder().url(server.url("/live").toString()).build())) {
      socket.awaitOpen();
      socket.send("{\"type\":\"session.closed\",\"reason\":\"idle\"}");
      Iterator<JsonNode> events = session.events().iterator();
      assertEquals("session.closed", events.next().path("type").asText());
      assertTrue(session.isClosed());
      assertTrue(session.awaitClosed(Duration.ZERO));
      assertTimeoutPreemptively(Duration.ofSeconds(2), () -> assertFalse(events.hasNext()));
    }
  }

  @Test
  void sessionClosedCompletesListenerDespiteShortReceiveTimeout() throws Exception {
    LiveServerSocket socket = enqueueUpgrade();
    try (DashScopeClient shortTimeoutClient =
            DashScopeClient.builder().apiKey("test-key").timeout(Duration.ofMillis(100)).build();
        QwenLiveSession session =
            shortTimeoutClient
                .audio()
                .live()
                .createSession(
                    QwenLiveParams.builder().url(server.url("/live").toString()).build())) {
      List<String> types = Collections.synchronizedList(new ArrayList<>());
      AtomicReference<Throwable> failure = new AtomicReference<>();
      AtomicInteger completions = new AtomicInteger();
      CountDownLatch finished = new CountDownLatch(1);
      session.setListener(
          new QwenLiveListener() {
            @Override
            public void onEvent(QwenLiveEvent event) {
              types.add(event.getWireType());
            }

            @Override
            public void onComplete() {
              completions.incrementAndGet();
              finished.countDown();
            }

            @Override
            public void onError(Throwable error) {
              failure.set(error);
              finished.countDown();
            }
          });
      session.connect();
      socket.awaitOpen();
      socket.send("{\"type\":\"session.closed\",\"reason\":\"idle\"}");
      assertTrue(finished.await(2, TimeUnit.SECONDS), "listener did not finish");
      assertTrue(session.awaitCompletion(Duration.ofSeconds(2)));
      assertNull(failure.get());
      assertEquals(1, completions.get());
      assertEquals(Collections.singletonList("session.closed"), types);
    }
  }

  @Test
  void duplicateSessionClosedDoesNotExtendDrainGrace() throws Exception {
    LiveServerSocket socket = enqueueUpgrade();
    ScheduledExecutorService duplicates = Executors.newSingleThreadScheduledExecutor();
    try (QwenLiveSession session = connect(socket)) {
      WebSocketListener inbound = listener(session);
      WebSocket ws = clientSocket(session);
      inbound.onMessage(ws, "{\"type\":\"session.closed\",\"reason\":\"idle\"}");
      Iterator<JsonNode> events = session.events().iterator();
      assertEquals("session.closed", events.next().path("type").asText());
      duplicates.scheduleAtFixedRate(
          () -> inbound.onMessage(ws, "{\"type\":\"session.closed\",\"reason\":\"duplicate\"}"),
          0,
          25,
          TimeUnit.MILLISECONDS);
      assertTimeoutPreemptively(Duration.ofSeconds(1), () -> assertFalse(events.hasNext()));
    } finally {
      duplicates.shutdownNow();
    }
  }

  @Test
  void receiveStillTimesOutBeforeSessionClosed() throws Exception {
    LiveServerSocket socket = enqueueUpgrade();
    try (DashScopeClient shortTimeoutClient =
            DashScopeClient.builder().apiKey("test-key").timeout(Duration.ofMillis(100)).build();
        QwenLiveSession session =
            shortTimeoutClient
                .audio()
                .live()
                .connect(QwenLiveParams.builder().url(server.url("/live").toString()).build())) {
      socket.awaitOpen();
      Iterator<JsonNode> events = session.events().iterator();
      assertThrows(ApiTimeoutException.class, events::hasNext);
      assertFalse(session.isClosed());
    }
  }

  @Test
  void lateErrorAfterSessionClosedIsDeliveredToPullStream() throws Exception {
    LiveServerSocket socket = enqueueUpgrade();
    try (QwenLiveSession session = connect(socket)) {
      socket.send("{\"type\":\"session.closed\",\"reason\":\"idle\"}");
      Thread.sleep(80);
      socket.send(
          "{\"type\":\"error\",\"error\":{\"type\":\"invalid_request_error\","
              + "\"code\":\"data_inspection_failed\",\"message\":\"blocked\"}}");
      Thread.sleep(80);
      socket.socket.get().close(1000, "bye");
      List<String> types = new ArrayList<>();
      for (JsonNode event : session.events()) {
        types.add(event.path("type").asText());
      }
      assertEquals(Arrays.asList("session.closed", "error"), types);
    }
  }

  @Test
  void lateErrorAfterSessionClosedIsDeliveredToListener() throws Exception {
    LiveServerSocket socket = enqueueUpgrade();
    QwenLiveSession session =
        client
            .audio()
            .live()
            .createSession(
                QwenLiveParams.builder().url(server.url("/api-ws/v1/realtime").toString()).build());
    List<String> types = Collections.synchronizedList(new ArrayList<>());
    CountDownLatch complete = new CountDownLatch(1);
    AtomicReference<Throwable> failure = new AtomicReference<>();
    session.setListener(
        new QwenLiveListener() {
          @Override
          public void onEvent(QwenLiveEvent event) {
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
      session.connect();
      socket.awaitOpen();
      socket.send("{\"type\":\"session.closed\",\"reason\":\"idle\"}");
      Thread.sleep(80);
      socket.send(
          "{\"type\":\"error\",\"error\":{\"type\":\"invalid_request_error\","
              + "\"code\":\"data_inspection_failed\",\"message\":\"blocked\"}}");
      Thread.sleep(80);
      socket.socket.get().close(1000, "bye");
      assertTrue(complete.await(5, TimeUnit.SECONDS), "listener never completed");
      assertNull(failure.get());
      assertEquals(Arrays.asList("session.closed", "error"), types);
    } finally {
      session.forceClose();
    }
  }

  @Test
  void closeDrainsBufferedEventsInsteadOfDroppingThem() throws Exception {
    LiveServerSocket socket = enqueueUpgrade();
    QwenLiveSession session = connect(socket);
    WebSocketListener inbound = listener(session);
    WebSocket ws = clientSocket(session);
    inbound.onMessage(ws, "{\"type\":\"session.output_audio.delta\",\"audio\":\"AQ==\"}");
    inbound.onMessage(ws, "{\"type\":\"session.output_audio.delta\",\"audio\":\"Ag==\"}");
    session.close();
    List<String> audio = new ArrayList<>();
    for (JsonNode event : session.events()) {
      audio.add(event.path("audio").asText());
    }
    assertEquals(Arrays.asList("AQ==", "Ag=="), audio);
  }
}
