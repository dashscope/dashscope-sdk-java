// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.*;

import com.alibaba.dashscope.errors.ApiTimeoutException;
import com.alibaba.dashscope.errors.PermissionDeniedException;
import com.alibaba.dashscope.resources.audio.RealtimeSession;
import com.alibaba.dashscope.resources.audio.RecognitionSession;
import com.alibaba.dashscope.resources.audio.SynthesisSession;
import com.alibaba.dashscope.transport.ws.WsConnectionInfo;
import com.alibaba.dashscope.transport.ws.WsSessionInfo;
import com.alibaba.dashscope.transport.ws.WsTaskInfo;
import com.alibaba.dashscope.types.audio.AsrSessionParams;
import com.alibaba.dashscope.types.audio.LastResponse;
import com.alibaba.dashscope.types.audio.RealtimeParams;
import com.alibaba.dashscope.types.audio.TtsSessionParams;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@ClearEnvironmentVariable(key = "DASHSCOPE_WEBSOCKET_OMNI_BASE_URL")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class AudioLifecycleMockTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private MockWebServer server;
  private DashScopeClient client;
  private final List<Peer> peers = new ArrayList<>();

  @BeforeEach
  void setUp() throws Exception {
    server = new MockWebServer();
    server.start();
    client =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .wsBaseUrl(
                server
                    .url("/ws?token=must-not-leak")
                    .newBuilder()
                    .username("test-user")
                    .password("test-password")
                    .build()
                    .toString())
            .timeout(Duration.ofSeconds(3))
            .maxRetries(0)
            .build();
  }

  @AfterEach
  void tearDown() throws Exception {
    try {
      client.close();
      for (Peer peer : peers) {
        assertTrue(peer.closed.await(5, TimeUnit.SECONDS), "socket remained open");
      }
    } finally {
      server.shutdown();
    }
  }

  @Test
  void asrFactoryIsLazyAndStartSignalsReadyWithoutWaitingForCallbacks() throws Exception {
    assertStartCallbacks(true);
  }

  @Test
  void ttsFactoryIsLazyAndStartSignalsReadyWithoutWaitingForCallbacks() throws Exception {
    assertStartCallbacks(false);
  }

  private void assertStartCallbacks(boolean asr) throws Exception {
    Peer peer = enqueue(false);
    CountDownLatch connectedEntered = new CountDownLatch(1);
    CountDownLatch releaseConnected = new CountDownLatch(1);
    BlockingQueue<Object> signals = new LinkedBlockingQueue<>();
    RequestOptions options =
        RequestOptions.builder()
            .onConnected(
                info -> {
                  connectedEntered.countDown();
                  await(releaseConnected);
                  signals.add(info);
                })
            .onTaskStarted(signals::add)
            .build()
            .toBuilder()
            .build();
    try {
      if (asr) {
        try (RecognitionSession session =
            client.audio().asr().createSession(asrParams(), options)) {
          assertEquals(0, server.getRequestCount());
          session.start();
          assertTrue(connectedEntered.await(5, TimeUnit.SECONDS));
          assertTrue(signals.isEmpty(), "task notification overtook connected");
          session.sendAudioFrame(new byte[] {1, 2});
          session.stop();
          releaseConnected.countDown();
          assertSignals(signals, session.getTaskId());
        }
      } else {
        try (SynthesisSession session = client.audio().tts().createSession(ttsParams(), options)) {
          assertEquals(0, server.getRequestCount());
          session.start();
          assertTrue(connectedEntered.await(5, TimeUnit.SECONDS));
          assertTrue(signals.isEmpty(), "task notification overtook connected");
          session.sendText("ready");
          session.stop();
          releaseConnected.countDown();
          assertSignals(signals, session.getTaskId());
        }
      }
      assertEquals(1, server.getRequestCount());
      assertEquals(1, peer.started.get());
    } finally {
      releaseConnected.countDown();
    }
  }

  private void assertSignals(BlockingQueue<Object> signals, String taskId) throws Exception {
    WsConnectionInfo connected = (WsConnectionInfo) next(signals);
    WsTaskInfo started = (WsTaskInfo) next(signals);
    assertEquals(101, connected.getStatusCode());
    assertEquals("handshake-rid", connected.getRequestId());
    assertEquals(server.url("/ws").toString().replaceFirst("http", "ws"), connected.getUrl());
    assertFalse(connected.getConnectionId().isEmpty());
    assertFalse(connected.getHandshakeDuration().isNegative());
    assertEquals(connected.getConnectionId(), started.getConnectionId());
    assertEquals(taskId, started.getTaskId());
    assertEquals("task-rid", started.getRequestId());
    assertTrue(signals.isEmpty());
  }

  @Test
  void asrTaskFinishedCallbackCarriesFinalUsage() throws Exception {
    assertFinishedUsage(true);
  }

  @Test
  void ttsTaskFinishedCallbackCarriesFinalUsage() throws Exception {
    assertFinishedUsage(false);
  }

  private void assertFinishedUsage(boolean asr) throws Exception {
    Peer peer = enqueue(false);
    peer.finishedPayload =
        "{\"output\":{},\"usage\":{\"input_tokens\":4,\"output_tokens\":6,"
            + "\"total_tokens\":10,\"characters\":9}}";
    BlockingQueue<LastResponse> finished = new LinkedBlockingQueue<>();
    RequestOptions options = RequestOptions.builder().onTaskFinished(finished::add).build();
    if (asr) {
      try (RecognitionSession session = client.audio().asr().createSession(asrParams(), options)) {
        session.start();
        session.sendAudioFrame(new byte[] {1});
        session.stop();
        assertFinished(finished, session.getTaskId());
      }
    } else {
      try (SynthesisSession session = client.audio().tts().createSession(ttsParams(), options)) {
        session.start();
        session.sendText("hello");
        session.stop();
        assertFinished(finished, session.getTaskId());
      }
    }
  }

  private void assertFinished(BlockingQueue<LastResponse> finished, String taskId)
      throws Exception {
    LastResponse terminal = next(finished);
    assertEquals("task-finished", terminal.getEvent());
    assertEquals(taskId, terminal.getTaskId());
    assertEquals("task-rid", terminal.getRequestId());
    assertNotNull(terminal.getUsage());
    assertEquals(4, terminal.getUsage().getInputTokens());
    assertEquals(10, terminal.getUsage().getTotalTokens());
    assertEquals(9, terminal.getUsage().getExtra().get("characters"));
  }

  @Test
  void asrFinishedWithoutUsageKeepsLatestObservedCounters() throws Exception {
    assertLatestUsage(true, "{}", 3);
  }

  @Test
  void ttsFinishedWithoutUsageKeepsLatestObservedCounters() throws Exception {
    assertLatestUsage(false, "{}", 3);
  }

  @Test
  void asrEmptyTerminalUsageDoesNotEraseObservedCounters() throws Exception {
    assertLatestUsage(true, "{\"usage\":{}}", 3);
  }

  @Test
  void ttsEmptyTerminalUsageDoesNotEraseObservedCounters() throws Exception {
    assertLatestUsage(false, "{\"usage\":{}}", 3);
  }

  @Test
  void asrTerminalUsageReplacesRatherThanSumsEarlierCounters() throws Exception {
    assertLatestUsage(true, "{\"usage\":{\"total_tokens\":2}}", 2);
  }

  @Test
  void ttsTerminalUsageReplacesRatherThanSumsEarlierCounters() throws Exception {
    assertLatestUsage(false, "{\"usage\":{\"total_tokens\":2}}", 2);
  }

  private void assertLatestUsage(boolean asr, String terminalPayload, int expected)
      throws Exception {
    Peer peer = enqueue(false);
    peer.finishedPayload = terminalPayload;
    BlockingQueue<LastResponse> finished = new LinkedBlockingQueue<>();
    RequestOptions options = RequestOptions.builder().onTaskFinished(finished::add).build();
    if (asr) {
      try (RecognitionSession session = client.audio().asr().createSession(asrParams(), options)) {
        session.start();
        peer.send(
            peer.socket,
            session.getTaskId(),
            "result-generated",
            "{\"usage\":{\"total_tokens\":7}}");
        peer.send(
            peer.socket,
            session.getTaskId(),
            "result-generated",
            "{\"usage\":{\"total_tokens\":3}}");
        session.stop();
        assertEquals(expected, session.getUsage().getTotalTokens());
        assertEquals(expected, session.getLastResponse().getUsage().getTotalTokens());
      }
    } else {
      try (SynthesisSession session = client.audio().tts().createSession(ttsParams(), options)) {
        session.start();
        peer.send(
            peer.socket,
            session.getTaskId(),
            "result-generated",
            "{\"usage\":{\"total_tokens\":7}}");
        peer.send(
            peer.socket,
            session.getTaskId(),
            "result-generated",
            "{\"usage\":{\"total_tokens\":3}}");
        session.stop();
        assertEquals(expected, session.getUsage().getTotalTokens());
        assertEquals(expected, session.getLastResponse().getUsage().getTotalTokens());
      }
    }
    LastResponse snapshot = next(finished);
    assertEquals("task-finished", snapshot.getEvent());
    assertEquals(expected, snapshot.getUsage().getTotalTokens());
    assertTrue(finished.isEmpty());
  }

  @Test
  void defaultReuseSignalsConnectedOnceAndEachTaskWithItsOwnOptions() throws Exception {
    enqueue(false);
    BlockingQueue<WsConnectionInfo> connections = new LinkedBlockingQueue<>();
    BlockingQueue<WsTaskInfo> tasks = new LinkedBlockingQueue<>();
    AtomicInteger unexpectedConnected = new AtomicInteger();
    {
      WsConnectionInfo info = null;
      for (int i = 0; i < 5; i++) {
        RequestOptions options =
            RequestOptions.builder()
                .onConnected(
                    i == 0 ? connections::add : ignored -> unexpectedConnected.incrementAndGet())
                .onTaskStarted(tasks::add)
                .build();
        String id;
        if (i % 2 == 0) {
          try (RecognitionSession session =
              client.audio().asr().createSession(asrParams(), options)) {
            session.start();
            id = session.getTaskId();
            session.stop();
            assertFalse(session.results().iterator().hasNext());
          }
        } else {
          try (SynthesisSession session =
              client.audio().tts().createSession(ttsParams(), options)) {
            session.start();
            id = session.getTaskId();
            session.stop();
            assertFalse(session.audioChunks().iterator().hasNext());
          }
        }
        if (info == null) info = next(connections);
        WsTaskInfo task = next(tasks);
        assertEquals(id, task.getTaskId());
        assertEquals(info.getConnectionId(), task.getConnectionId());
      }
      assertTrue(connections.isEmpty());
      assertEquals(0, unexpectedConnected.get());
      assertEquals(1, server.getRequestCount());
    }
  }

  @Test
  void taskCallbackCanSendAndStopWithoutDeadlockingSession() throws Exception {
    enqueue(false);
    BlockingQueue<Throwable> failures = new LinkedBlockingQueue<>();
    CountDownLatch completed = new CountDownLatch(1);
    RecognitionSession[] holder = new RecognitionSession[1];
    RequestOptions options =
        RequestOptions.builder()
            .onTaskStarted(
                info -> {
                  try {
                    holder[0].sendAudioFrame(new byte[] {3});
                    holder[0].stop();
                  } catch (Throwable error) {
                    failures.add(error);
                  } finally {
                    completed.countDown();
                  }
                })
            .build();
    try (RecognitionSession session = client.audio().asr().createSession(asrParams(), options)) {
      holder[0] = session;
      session.start();
      assertTrue(completed.await(5, TimeUnit.SECONDS));
      assertTrue(failures.isEmpty(), failures.toString());
    }
  }

  @Test
  void failingCallbackDoesNotPoisonFollowingNotificationsOrTask() throws Exception {
    enqueue(false);
    BlockingQueue<WsTaskInfo> tasks = new LinkedBlockingQueue<>();
    RequestOptions options =
        RequestOptions.builder()
            .onConnected(
                info -> {
                  throw new IllegalStateException("user callback failure");
                })
            .onTaskStarted(tasks::add)
            .build();
    try (SynthesisSession session = client.audio().tts().createSession(ttsParams(), options)) {
      session.start();
      assertEquals(session.getTaskId(), next(tasks).getTaskId());
      session.sendText("still works");
      session.stop();
    }
  }

  @Test
  void failedHandshakeDoesNotEmitConnectedOrTaskStarted() {
    server.enqueue(new MockResponse().setResponseCode(403));
    AtomicInteger signals = new AtomicInteger();
    RequestOptions options =
        RequestOptions.builder()
            .onConnected(info -> signals.incrementAndGet())
            .onTaskStarted(info -> signals.incrementAndGet())
            .build();
    try (RecognitionSession session = client.audio().asr().createSession(asrParams(), options)) {
      assertThrows(PermissionDeniedException.class, session::start);
      assertEquals(0, signals.get());
    }
  }

  @Test
  void taskStartTimeoutStillReportsSuccessfulPhysicalConnection() throws Exception {
    Peer peer = enqueue(false);
    peer.replyToRun = false;
    BlockingQueue<WsConnectionInfo> connections = new LinkedBlockingQueue<>();
    AtomicInteger tasks = new AtomicInteger();
    RequestOptions options =
        RequestOptions.builder()
            .timeout(Duration.ofMillis(200))
            .onConnected(connections::add)
            .onTaskStarted(info -> tasks.incrementAndGet())
            .build();
    try (SynthesisSession session = client.audio().tts().createSession(ttsParams(), options)) {
      assertThrows(ApiTimeoutException.class, session::start);
      assertEquals(101, next(connections).getStatusCode());
      assertEquals(0, tasks.get());
    }
  }

  @Test
  void omniSignalsSessionCreatedWithoutConsumingEventsAndReconnectGetsNewConnectionId()
      throws Exception {
    BlockingQueue<WsConnectionInfo> connections = new LinkedBlockingQueue<>();
    BlockingQueue<WsSessionInfo> sessions = new LinkedBlockingQueue<>();
    RequestOptions options =
        RequestOptions.builder()
            .onConnected(connections::add)
            .onSessionCreated(sessions::add)
            .build();
    enqueue(true);
    try (RealtimeSession session = client.audio().realtime().connect(omniParams(), options)) {
      WsConnectionInfo first = next(connections);
      WsSessionInfo ready = next(sessions);
      assertEquals(first.getConnectionId(), ready.getConnectionId());
      assertEquals("omni-session", ready.getSessionId());
      assertEquals("session.created", session.events().iterator().next().path("type").asText());
      session.close();
      enqueue(true);
      session.connect();
      WsConnectionInfo second = next(connections);
      assertNotEquals(first.getConnectionId(), second.getConnectionId());
      assertEquals(second.getConnectionId(), next(sessions).getConnectionId());
      session.close();
      assertEquals(2, server.getRequestCount());
    }
  }

  @Test
  void reusingRequestOptionsDoesNotSerializeCallbacksAcrossConnections() throws Exception {
    enqueue(true);
    enqueue(true);
    CountDownLatch firstEntered = new CountDownLatch(1);
    CountDownLatch releaseFirst = new CountDownLatch(1);
    BlockingQueue<WsConnectionInfo> notified = new LinkedBlockingQueue<>();
    AtomicInteger count = new AtomicInteger();
    RequestOptions options =
        RequestOptions.builder()
            .onConnected(
                info -> {
                  if (count.incrementAndGet() == 1) {
                    firstEntered.countDown();
                    await(releaseFirst);
                  }
                  notified.add(info);
                })
            .build();
    try (RealtimeSession first = client.audio().realtime().connect(omniParams(), options)) {
      assertTrue(firstEntered.await(5, TimeUnit.SECONDS));
      try (RealtimeSession second = client.audio().realtime().connect(omniParams(), options)) {
        WsConnectionInfo secondInfo = next(notified);
        second.close();
        releaseFirst.countDown();
        assertNotEquals(secondInfo.getConnectionId(), next(notified).getConnectionId());
      }
      first.close();
    } finally {
      releaseFirst.countDown();
    }
  }

  private static AsrSessionParams asrParams() {
    return AsrSessionParams.builder()
        .model("paraformer-realtime-v2")
        .format("pcm")
        .sampleRate(16000)
        .build();
  }

  private static TtsSessionParams ttsParams() {
    return TtsSessionParams.builder().model("cosyvoice-v2").voice("longxiaochun").build();
  }

  private static RealtimeParams omniParams() {
    return RealtimeParams.builder().model("qwen3.8-omni-flash-realtime").build();
  }

  private static <T> T next(BlockingQueue<T> queue) throws InterruptedException {
    T value = queue.poll(5, TimeUnit.SECONDS);
    assertNotNull(value, "lifecycle notification missing");
    return value;
  }

  private static void await(CountDownLatch latch) {
    try {
      if (!latch.await(10, TimeUnit.SECONDS)) {
        throw new IllegalStateException("callback release timed out");
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }

  private Peer enqueue(boolean omni) {
    Peer peer = new Peer(omni);
    peers.add(peer);
    server.enqueue(
        new MockResponse().withWebSocketUpgrade(peer).addHeader("X-Request-Id", "handshake-rid"));
    return peer;
  }

  private static final class Peer extends WebSocketListener {
    final boolean omni;
    final CountDownLatch closed = new CountDownLatch(1);
    final AtomicInteger started = new AtomicInteger();
    volatile boolean replyToRun = true;
    volatile String finishedPayload = "{}";
    volatile WebSocket socket;

    Peer(boolean omni) {
      this.omni = omni;
    }

    @Override
    public void onOpen(WebSocket socket, Response response) {
      this.socket = socket;
      if (omni) {
        socket.send("{\"type\":\"session.created\",\"session\":{\"id\":\"omni-session\"}}");
      }
    }

    @Override
    public void onMessage(WebSocket socket, String text) {
      try {
        JsonNode frame = MAPPER.readTree(text);
        if (omni) {
          return;
        }
        String action = frame.path("header").path("action").asText();
        String id = frame.path("header").path("task_id").asText();
        if ("run-task".equals(action) && replyToRun) {
          started.incrementAndGet();
          send(socket, id, "task-started", "{}");
        } else if ("finish-task".equals(action)) {
          send(socket, id, "task-finished", finishedPayload);
        }
      } catch (Exception e) {
        throw new IllegalStateException(e);
      }
    }

    private void send(WebSocket socket, String id, String event, String payload) {
      socket.send(
          "{\"header\":{\"task_id\":\""
              + id
              + "\",\"event\":\""
              + event
              + "\",\"request_id\":\"task-rid\"},\"payload\":"
              + payload
              + "}");
    }

    @Override
    public void onClosing(WebSocket socket, int code, String reason) {
      socket.close(code, reason);
    }

    @Override
    public void onClosed(WebSocket socket, int code, String reason) {
      closed.countDown();
    }

    @Override
    public void onFailure(WebSocket socket, Throwable error, Response response) {
      closed.countDown();
    }
  }
}
