// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.*;

import com.alibaba.dashscope.errors.ApiConnectionException;
import com.alibaba.dashscope.errors.ApiStatusException;
import com.alibaba.dashscope.errors.ApiTimeoutException;
import com.alibaba.dashscope.errors.SdkException;
import com.alibaba.dashscope.resources.audio.RecognitionSession;
import com.alibaba.dashscope.resources.audio.SynthesisSession;
import com.alibaba.dashscope.transport.ws.TaskChannel;
import com.alibaba.dashscope.transport.ws.WsConnection;
import com.alibaba.dashscope.types.audio.AsrResult;
import com.alibaba.dashscope.types.audio.AsrSessionParams;
import com.alibaba.dashscope.types.audio.TtsSessionParams;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okio.ByteString;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@ClearEnvironmentVariable(key = "DASHSCOPE_WEBSOCKET_BASE_URL")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
@SetEnvironmentVariable(key = "DASHSCOPE_HTTP_MAX_KEEPALIVE_CONNECTIONS", value = "20")
class AudioConnectionPoolMockTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  private enum Mode {
    ASR,
    TTS
  }

  private enum Fault {
    NONE,
    BUSINESS,
    TIMEOUT,
    MALFORMED,
    DISCONNECT,
    OVERFLOW
  }

  private MockWebServer server;
  private OkHttpClient http;
  private DashScopeClient client;
  private final List<PoolPeer> peers = new CopyOnWriteArrayList<>();
  private final List<WsConnection> connections = new CopyOnWriteArrayList<>();
  private final Set<String> taskIds = ConcurrentHashMap.newKeySet();
  private final Set<String> leased = ConcurrentHashMap.newKeySet();
  private final ConcurrentHashMap<String, Fault> faults = new ConcurrentHashMap<>();
  private final AtomicReference<Throwable> peerFailure = new AtomicReference<>();
  private final AtomicInteger activeTasks = new AtomicInteger();
  private final AtomicInteger peakTasks = new AtomicInteger();
  private CountDownLatch firstWave = new CountDownLatch(0);
  private int capacity = 16;

  @BeforeEach
  void setUp() throws IOException {
    server = new MockWebServer();
    server.setDispatcher(
        new Dispatcher() {
          @Override
          public MockResponse dispatch(RecordedRequest request) {
            if ("/health".equals(request.getPath())) return new MockResponse().setBody("healthy");
            PoolPeer peer = new PoolPeer();
            peers.add(peer);
            return new MockResponse().withWebSocketUpgrade(peer);
          }
        });
    server.start();
    http = new OkHttpClient();
    client =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .wsBaseUrl(server.url("/api-ws/v1/inference").toString())
            .httpClient(http)
            .timeout(Duration.ofSeconds(3))
            .maxRetries(0)
            .build();
  }

  @AfterEach
  void tearDown() throws Exception {
    try {
      client.close();
      assertTrue(leased.isEmpty(), "task lease leaked");
      for (WsConnection connection : connections) {
        Thread reader = (Thread) AudioTestChannels.field(connection, "reader");
        reader.join(2000);
        assertFalse(reader.isAlive(), "pooled connection reader leaked");
      }
      for (PoolPeer peer : peers) {
        assertTrue(peer.closed.await(5, TimeUnit.SECONDS), "pooled socket stayed open");
        if (peer.failure != null) {
          assertTrue(
              peer.fault == Fault.MALFORMED || peer.fault == Fault.OVERFLOW,
              "only intentionally invalid frames may abort the close handshake");
          assertInstanceOf(IOException.class, peer.failure);
          assertEquals(-1, peer.closeCode);
        } else {
          assertEquals(peer.fault == Fault.DISCONNECT ? 1011 : 1000, peer.closeCode);
        }
      }
      assertNull(peerFailure.get(), "mock peer rejected the SDK protocol");
    } finally {
      for (WsConnection connection : connections) connection.close();
      http.dispatcher().executorService().shutdown();
      http.connectionPool().evictAll();
      server.shutdown();
    }
  }

  @Test
  void concurrentBorrowReturnReusesConnectionsAcrossThreadsWithoutCrossTalk() throws Exception {
    firstWave = new CountDownLatch(12);
    CyclicBarrier ready = new CyclicBarrier(12);
    CyclicBarrier allAcquired = new CyclicBarrier(12);
    ExecutorService workers = Executors.newFixedThreadPool(12);
    List<Future<?>> futures = new ArrayList<>();
    try {
      for (int worker = 0; worker < 12; worker++) {
        final int id = worker;
        futures.add(
            workers.submit(
                () -> {
                  for (int round = 0; round < 6; round++) {
                    ready.await(10, TimeUnit.SECONDS);
                    runTask(
                        (id + round) % 2 == 0 ? Mode.ASR : Mode.TTS,
                        "worker-" + id + "-round-" + round,
                        Duration.ofSeconds(3),
                        allAcquired);
                  }
                  return null;
                }));
      }
      for (Future<?> future : futures) future.get(30, TimeUnit.SECONDS);
      assertTrue(leased.isEmpty());
      assertEquals(12, peakTasks.get(), "tasks never exercised simultaneous exclusive leases");
      assertEquals(72, taskIds.size());
      assertEquals(12, server.getRequestCount(), "successful exhaustion opened another socket");
      for (int i = 0; i < 4; i++) runTask(Mode.TTS, "main-thread-" + i, Duration.ofSeconds(3));
      assertEquals(76, taskIds.size());
      assertEquals(12, server.getRequestCount());
    } finally {
      for (Future<?> future : futures) future.cancel(true);
      workers.shutdownNow();
      assertTrue(workers.awaitTermination(5, TimeUnit.SECONDS));
    }
  }

  @Test
  void terminalBusinessErrorsInvalidateRatherThanReturnConnections() throws Exception {
    for (Mode mode : Mode.values()) {
      faults.put("business-failure", Fault.BUSINESS);
      ApiStatusException failure =
          assertThrows(
              ApiStatusException.class,
              () -> runTask(mode, "business-failure", Duration.ofSeconds(3)));
      assertEquals("PoolTaskRejected", failure.getCode());
      WsConnection broken = connections.get(connections.size() - 1);
      assertReplacementWorks(broken, mode);
    }
    assertEquals(3, server.getRequestCount());
    assertEquals(4, taskIds.size());
  }

  @Test
  void failedAsrLeaseDoesNotInterruptAnotherPooledConnection() throws Exception {
    assertConcurrentFailureIsolation(Mode.ASR);
  }

  @Test
  void failedTtsLeaseDoesNotInterruptAnotherPooledConnection() throws Exception {
    assertConcurrentFailureIsolation(Mode.TTS);
  }

  private void assertConcurrentFailureIsolation(Mode mode) throws Exception {
    firstWave = new CountDownLatch(2);
    faults.put("timed-out", Fault.TIMEOUT);
    CountDownLatch invalidated = new CountDownLatch(1);
    ExecutorService workers = Executors.newFixedThreadPool(2);
    AtomicReference<String> survivorId = new AtomicReference<>();
    try {
      Future<?> failed =
          workers.submit(
              () -> {
                try {
                  assertThrows(
                      ApiTimeoutException.class,
                      () -> runTask(mode, "timed-out", Duration.ofMillis(200)));
                } finally {
                  invalidated.countDown();
                }
              });
      Future<?> survivor =
          workers.submit(
              () -> {
                try {
                  if (mode == Mode.ASR) {
                    try (RecognitionSession session = asr()) {
                      session.start();
                      TaskChannel ch = observe(session);
                      survivorId.set(ch.connectionInfo().getConnectionId());
                      try {
                        assertTrue(firstWave.await(5, TimeUnit.SECONDS));
                        assertTrue(invalidated.await(5, TimeUnit.SECONDS));
                        session.sendAudioFrame("survivor".getBytes(StandardCharsets.UTF_8));
                        session.stop();
                        List<String> results = new ArrayList<>();
                        for (AsrResult result : session.results())
                          results.add(result.getSentence().getText());
                        assertEquals(Collections.singletonList("survivor"), results);
                      } finally {
                        unobserve(ch);
                      }
                    }
                  } else {
                    try (SynthesisSession session = tts()) {
                      session.start();
                      TaskChannel ch = observe(session);
                      survivorId.set(ch.connectionInfo().getConnectionId());
                      try {
                        assertTrue(firstWave.await(5, TimeUnit.SECONDS));
                        assertTrue(invalidated.await(5, TimeUnit.SECONDS));
                        session.sendText("survivor");
                        session.stop();
                        java.util.Iterator<byte[]> chunks = session.audioChunks().iterator();
                        assertArrayEquals(
                            "survivor".getBytes(StandardCharsets.UTF_8), chunks.next());
                        assertFalse(chunks.hasNext());
                      } finally {
                        unobserve(ch);
                      }
                    }
                  }
                  return null;
                } catch (Exception e) {
                  throw new RuntimeException(e);
                }
              });
      failed.get(10, TimeUnit.SECONDS);
      survivor.get(10, TimeUnit.SECONDS);
      assertEquals(survivorId.get(), runTask(mode, "survived-again", Duration.ofSeconds(3)));
      // An active borrower is exclusive: a parallel borrower must replenish the retired socket.
      try (RecognitionSession active = asr()) {
        active.start();
        TaskChannel ch = observe(active);
        try {
          assertEquals(survivorId.get(), ch.connectionInfo().getConnectionId());
          assertNotEquals(survivorId.get(), runTask(mode, "replenished", Duration.ofSeconds(3)));
          active.sendAudioFrame("active-survivor".getBytes(StandardCharsets.UTF_8));
          active.stop();
          List<String> results = new ArrayList<>();
          for (AsrResult result : active.results()) results.add(result.getSentence().getText());
          assertEquals(Collections.singletonList("active-survivor"), results);
        } finally {
          unobserve(ch);
        }
      }
      assertEquals(3, server.getRequestCount());
    } finally {
      workers.shutdownNow();
      assertTrue(workers.awaitTermination(5, TimeUnit.SECONDS));
    }
  }

  @Test
  void timedOutAsrConnectionIsInvalidatedAndReplaced() throws Exception {
    assertFaultReplacement(Mode.ASR, Fault.TIMEOUT);
  }

  @Test
  void timedOutTtsConnectionIsInvalidatedAndReplaced() throws Exception {
    assertFaultReplacement(Mode.TTS, Fault.TIMEOUT);
  }

  @Test
  void malformedAsrConnectionIsInvalidatedAndReplaced() throws Exception {
    assertFaultReplacement(Mode.ASR, Fault.MALFORMED);
  }

  @Test
  void malformedTtsConnectionIsInvalidatedAndReplaced() throws Exception {
    assertFaultReplacement(Mode.TTS, Fault.MALFORMED);
  }

  @Test
  void disconnectedAsrConnectionIsInvalidatedAndReplaced() throws Exception {
    assertFaultReplacement(Mode.ASR, Fault.DISCONNECT);
  }

  @Test
  void disconnectedTtsConnectionIsInvalidatedAndReplaced() throws Exception {
    assertFaultReplacement(Mode.TTS, Fault.DISCONNECT);
  }

  @Test
  void overflowingAsrConnectionIsInvalidatedAndReplaced() throws Exception {
    assertFaultReplacement(Mode.ASR, Fault.OVERFLOW);
  }

  @Test
  void overflowingTtsConnectionIsInvalidatedAndReplaced() throws Exception {
    assertFaultReplacement(Mode.TTS, Fault.OVERFLOW);
  }

  private void assertFaultReplacement(Mode mode, Fault fault) throws Exception {
    capacity = 8;
    faults.put("broken", fault);
    RuntimeException failure =
        assertThrows(RuntimeException.class, () -> runTask(mode, "broken", Duration.ofMillis(200)));
    if (fault == Fault.TIMEOUT) assertInstanceOf(ApiTimeoutException.class, failure);
    else if (fault == Fault.OVERFLOW)
      assertEquals("sdk.ws.QueueCapacityExceeded", ((SdkException) failure).getCode());
    else if (fault == Fault.MALFORMED)
      assertEquals("sdk.ws.ProtocolError", ((SdkException) failure).getCode());
    else if (fault == Fault.DISCONNECT) assertInstanceOf(ApiConnectionException.class, failure);
    WsConnection broken = connections.get(0);
    assertThrows(SdkException.class, () -> broken.attach("must-not-reuse"));
    assertReplacementWorks(broken, mode);
    assertEquals(2, server.getRequestCount());
  }

  @Test
  void closingUnfinishedBinaryTasksEvictsBothAsrAndTtsConnections() throws Exception {
    for (Mode mode : Mode.values()) {
      WsConnection broken;
      if (mode == Mode.ASR) {
        try (RecognitionSession session = asr()) {
          session.start();
          broken = AudioTestChannels.physical(session);
        }
      } else {
        try (SynthesisSession session = tts()) {
          session.start();
          broken = AudioTestChannels.physical(session);
        }
      }
      assertThrows(SdkException.class, () -> broken.attach("early-close"));
      assertReplacementWorks(broken, mode);
    }
    assertEquals(3, server.getRequestCount());
  }

  @Test
  void idlePeerDisconnectIsReplacedBeforeNextDefaultBorrow() throws Exception {
    String oldId = runTask(Mode.ASR, "before-idle", Duration.ofSeconds(3));
    PoolPeer peer = peers.get(0);
    assertTrue(peer.socket.close(1000, "idle timeout"));
    assertTrue(peer.closed.await(5, TimeUnit.SECONDS));
    Thread reader = (Thread) AudioTestChannels.field(connections.get(0), "reader");
    reader.join(2000);
    assertFalse(reader.isAlive());
    assertNotEquals(oldId, runTask(Mode.TTS, "fresh", Duration.ofSeconds(3)));
    assertEquals(2, server.getRequestCount());
  }

  @Test
  void exhaustedIdlePoolOpensExclusiveSocketWithoutDisturbingBorrowedTask() throws Exception {
    try (RecognitionSession session = asr()) {
      session.start();
      TaskChannel ch = observe(session);
      try {
        assertNotEquals(
            ch.connectionInfo().getConnectionId(),
            runTask(Mode.TTS, "parallel", Duration.ofSeconds(3)));
        session.sendAudioFrame("still-active".getBytes(StandardCharsets.UTF_8));
        session.stop();
        java.util.Iterator<AsrResult> results = session.results().iterator();
        assertEquals("still-active", results.next().getSentence().getText());
        assertFalse(results.hasNext());
      } finally {
        unobserve(ch);
      }
    }
    assertEquals(2, server.getRequestCount());
    runTask(Mode.ASR, "reused", Duration.ofSeconds(3));
    assertEquals(2, server.getRequestCount());
  }

  @Test
  void closingRootDestroysActiveAndReturnedSocketsWithoutClosingInjectedHttpClient()
      throws Exception {
    runTask(Mode.ASR, "returned", Duration.ofSeconds(3));
    try (SynthesisSession session = tts();
        RecognitionSession parallel = asr()) {
      session.start();
      parallel.start();
      WsConnection active = AudioTestChannels.physical(session);
      client.close();
      assertThrows(SdkException.class, () -> session.sendText("root closed"));
      assertThrows(SdkException.class, () -> active.attach("closed-root"));
      assertThrows(SdkException.class, parallel::stop);
    }
    assertFalse(http.dispatcher().executorService().isShutdown());
    try (Response response =
        http.newCall(new Request.Builder().url(server.url("/health")).build()).execute()) {
      assertEquals("healthy", response.body().string());
    }
  }

  private void assertReplacementWorks(WsConnection old, Mode mode) throws Exception {
    runTask(mode, "replacement-" + mode, Duration.ofSeconds(3));
    assertNotSame(old, connections.get(connections.size() - 1));
    assertFalse(old.isIdleEligible());
  }

  private RecognitionSession asr() {
    return client
        .audio()
        .asr()
        .createSession(
            AsrSessionParams.builder()
                .model("paraformer-realtime-v2")
                .format("pcm")
                .sampleRate(16000)
                .build(),
            RequestOptions.builder().wsQueueCapacity(capacity).build());
  }

  private SynthesisSession tts() {
    return client
        .audio()
        .tts()
        .createSession(
            TtsSessionParams.builder()
                .model("cosyvoice-v2")
                .voice("longxiaochun")
                .format("pcm")
                .build(),
            RequestOptions.builder().wsQueueCapacity(capacity).build());
  }

  private TaskChannel observe(Object session) throws Exception {
    TaskChannel ch = AudioTestChannels.channel(session);
    WsConnection physical = AudioTestChannels.physical(ch);
    if (!connections.contains(physical)) connections.add(physical);
    assertTrue(
        leased.add(ch.connectionInfo().getConnectionId()), "one physical socket leased twice");
    return ch;
  }

  private void unobserve(TaskChannel ch) {
    assertTrue(leased.remove(ch.connectionInfo().getConnectionId()));
  }

  private String runTask(Mode mode, String payload, Duration timeout) throws Exception {
    return runTask(mode, payload, timeout, null);
  }

  private String runTask(Mode mode, String payload, Duration timeout, CyclicBarrier allAcquired)
      throws Exception {
    if (mode == Mode.ASR) {
      try (RecognitionSession session = asr()) {
        session.start();
        TaskChannel ch = observe(session);
        try {
          assertTrue(firstWave.await(5, TimeUnit.SECONDS));
          // Exhaustion returns the socket before unobserve; acquire the whole round first.
          if (allAcquired != null) allAcquired.await(5, TimeUnit.SECONDS);
          session.sendAudioFrame(payload.getBytes(StandardCharsets.UTF_8));
          session.stop(timeout);
          List<String> results = new ArrayList<>();
          for (AsrResult result : session.results()) results.add(result.getSentence().getText());
          assertEquals(Collections.singletonList(payload), results);
          return ch.connectionInfo().getConnectionId();
        } finally {
          unobserve(ch);
        }
      }
    }
    try (SynthesisSession session = tts()) {
      session.start();
      TaskChannel ch = observe(session);
      try {
        assertTrue(firstWave.await(5, TimeUnit.SECONDS));
        if (allAcquired != null) allAcquired.await(5, TimeUnit.SECONDS);
        session.sendText(payload);
        session.stop(timeout);
        List<byte[]> chunks = new ArrayList<>();
        for (byte[] chunk : session.audioChunks()) chunks.add(chunk);
        assertEquals(1, chunks.size());
        assertArrayEquals(payload.getBytes(StandardCharsets.UTF_8), chunks.get(0));
        return ch.connectionInfo().getConnectionId();
      } finally {
        unobserve(ch);
      }
    }
  }

  private final class PoolPeer extends WebSocketListener {
    final CountDownLatch closed = new CountDownLatch(1);
    volatile WebSocket socket;
    volatile Fault fault = Fault.NONE;
    volatile int closeCode = -1;
    volatile Throwable failure;
    String taskId;
    boolean recognition;
    String payload;

    @Override
    public void onOpen(WebSocket socket, Response response) {
      this.socket = socket;
    }

    @Override
    public void onMessage(WebSocket socket, String text) {
      try {
        JsonNode frame = MAPPER.readTree(text);
        String action = frame.at("/header/action").asText();
        String id = frame.at("/header/task_id").asText();
        if ("run-task".equals(action)) {
          assertNull(taskId, "overlapping task on an exclusive socket");
          assertFalse(id.isEmpty());
          assertTrue(taskIds.add(id), "task ID reused across leases");
          taskId = id;
          String function = frame.at("/payload/function").asText();
          assertTrue("recognition".equals(function) || "SpeechSynthesizer".equals(function));
          recognition = "recognition".equals(function);
          peakTasks.accumulateAndGet(activeTasks.incrementAndGet(), Math::max);
          firstWave.countDown();
          send(event("task-started"));
          return;
        }
        assertEquals(taskId, id);
        if ("continue-task".equals(action)) {
          assertFalse(recognition);
          assertNull(payload);
          payload = frame.at("/payload/input/text").asText();
          return;
        }
        assertEquals("finish-task", action);
        if (payload == null) payload = "";
        fault = faults.getOrDefault(payload, Fault.NONE);
        if (fault == Fault.TIMEOUT) return;
        if (fault == Fault.MALFORMED) {
          assertTrue(socket.send("{not-json"));
          return;
        }
        if (fault == Fault.DISCONNECT) {
          assertTrue(socket.close(1011, "connection lost"));
          return;
        }
        if (fault == Fault.OVERFLOW) {
          for (int i = 0; i < 32; i++) result();
          return;
        }
        if (fault == Fault.BUSINESS) {
          ObjectNode failed = event("task-failed");
          ((ObjectNode) failed.get("header"))
              .put("error_code", "PoolTaskRejected")
              .put("error_message", "rejected task");
          send(failed);
        } else {
          result();
          send(event("task-finished"));
        }
        activeTasks.decrementAndGet();
        taskId = null;
        payload = null;
      } catch (Throwable error) {
        peerFailure.compareAndSet(null, error);
        socket.close(1011, "invalid protocol");
      }
    }

    @Override
    public void onMessage(WebSocket socket, ByteString bytes) {
      try {
        assertNotNull(taskId);
        assertTrue(recognition);
        assertNull(payload);
        payload = bytes.utf8();
      } catch (Throwable error) {
        peerFailure.compareAndSet(null, error);
        socket.close(1011, "invalid binary");
      }
    }

    private ObjectNode event(String type) {
      ObjectNode frame = MAPPER.createObjectNode();
      frame.putObject("header").put("event", type).put("task_id", taskId);
      frame.putObject("payload");
      return frame;
    }

    private void result() {
      if (recognition) {
        ObjectNode result = event("result-generated");
        ((ObjectNode) result.get("payload"))
            .putObject("output")
            .putObject("sentence")
            .put("text", payload)
            .put("begin_time", 0)
            .put("end_time", 100)
            .put("sentence_end", true);
        send(result);
      } else {
        socket.send(ByteString.encodeUtf8(payload));
      }
    }

    private void send(ObjectNode frame) {
      socket.send(frame.toString());
    }

    @Override
    public void onClosing(WebSocket socket, int code, String reason) {
      socket.close(code, reason);
    }

    @Override
    public void onClosed(WebSocket socket, int code, String reason) {
      closeCode = code;
      closed.countDown();
    }

    @Override
    public void onFailure(WebSocket socket, Throwable error, Response response) {
      failure = error;
      closed.countDown();
    }
  }
}
