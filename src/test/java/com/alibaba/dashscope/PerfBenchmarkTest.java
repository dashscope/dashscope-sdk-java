// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.config.ConfigResolver;
import com.alibaba.dashscope.errors.ApiStatusException;
import com.alibaba.dashscope.resources.audio.AudioService;
import com.alibaba.dashscope.resources.audio.RecognitionSession;
import com.alibaba.dashscope.resources.audio.SynthesisSession;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.transport.ws.WsConnection;
import com.alibaba.dashscope.types.audio.AsrResult;
import com.alibaba.dashscope.types.audio.AsrSessionParams;
import com.alibaba.dashscope.types.audio.TtsSessionParams;
import com.alibaba.dashscope.types.completions.ChatCompletionCreateParams;
import com.alibaba.dashscope.types.messages.Message;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.ConnectionPool;
import okhttp3.OkHttpClient;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okio.ByteString;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

/**
 * M5 benchmarks (design §9, audio §11): connection-reuse gain and downlink throughput on loopback
 * against MockWebServer. Numbers are printed with a {@code [PERF]} prefix and harvested into
 * md/dashscope-3.0-perf.md; the test asserts only functional correctness, never timing, so it is
 * safe to run in CI.
 */
@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@ClearEnvironmentVariable(key = "DASHSCOPE_WEBSOCKET_BASE_URL")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class PerfBenchmarkTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final int ASR_CYCLES = 100;
  private static final int HTTP_REQUESTS = 200;
  private static final int HTTP_WARMUP = 20;
  private static final int TTS_CHUNK_BYTES = 48 * 1024;
  private static final int TTS_CHUNKS = 350; // ~16 MB downlink

  private static final String CHAT_JSON =
      "{\"output\":{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"role\":\"assistant\","
          + "\"content\":\"你好\"}}]},\"usage\":{\"input_tokens\":10,\"output_tokens\":5,"
          + "\"total_tokens\":15},\"request_id\":\"req-bench\"}";

  private MockWebServer server;
  private HttpTransport transport;
  private AudioService audio;

  @BeforeEach
  void setUp() throws IOException {
    server = new MockWebServer();
    server.start();
    transport =
        new HttpTransport(
            ConfigResolver.resolve(
                ClientOptions.builder()
                    .apiKey("bench-key")
                    .baseUrl(server.url("/").toString())
                    .wsBaseUrl(server.url("/api-ws/v1/inference").toString())
                    .timeout(Duration.ofSeconds(30))
                    .maxRetries(0)
                    .build()));
    audio = new AudioService(transport);
  }

  @AfterEach
  void tearDown() throws IOException {
    transport.close();
    server.shutdown();
  }

  /** Task-protocol endpoint: asr and tts behaviors keyed by payload.function. */
  private static final class BenchSocket extends WebSocketListener {
    private final CountDownLatch opened = new CountDownLatch(1);
    private final AtomicReference<WebSocket> socket = new AtomicReference<>();

    @Override
    public void onOpen(WebSocket webSocket, okhttp3.Response response) {
      socket.set(webSocket);
      opened.countDown();
    }

    @Override
    public void onMessage(WebSocket webSocket, String text) {
      try {
        JsonNode frame = MAPPER.readTree(text);
        String action = frame.get("header").get("action").asText();
        String taskId = frame.get("header").get("task_id").asText();
        if ("run-task".equals(action)) {
          String function = frame.get("payload").get("function").asText();
          sendEvent(taskId, "task-started", null);
          if ("SpeechSynthesizer".equals(function)) {
            streamAudio(webSocket, taskId);
          } else {
            sendEvent(
                taskId,
                "result-generated",
                "{\"output\":{\"sentence\":{\"begin_time\":0,\"end_time\":100,"
                    + "\"text\":\"你好\",\"sentence_end\":true}}}");
          }
        } else if ("finish-task".equals(action)) {
          sendEvent(taskId, "task-finished", usagePayload());
        }
      } catch (IOException e) {
        throw new RuntimeException(e);
      }
    }

    @Override
    public void onClosing(WebSocket webSocket, int code, String reason) {
      webSocket.close(code, reason);
    }

    /**
     * Streams the TTS payload on a separate thread with backpressure: okhttp closes the socket when
     * its outgoing queue exceeds 16 MB, so production pauses while more than 4 MB is undelivered.
     */
    private void streamAudio(WebSocket webSocket, String taskId) {
      Thread sender =
          new Thread(
              () -> {
                byte[] chunk = new byte[TTS_CHUNK_BYTES];
                for (int i = 0; i < TTS_CHUNKS; i++) {
                  while (webSocket.queueSize() > 4 * 1024 * 1024) {
                    try {
                      Thread.sleep(1);
                    } catch (InterruptedException e) {
                      Thread.currentThread().interrupt();
                      return;
                    }
                  }
                  if (!webSocket.send(ByteString.of(chunk, 0, chunk.length))) {
                    return;
                  }
                }
                sendEvent(taskId, "task-finished", usagePayload());
              },
              "bench-tts-sender");
      sender.setDaemon(true);
      sender.start();
    }

    void awaitOpen() throws InterruptedException {
      assertTrue(opened.await(10, TimeUnit.SECONDS), "bench server socket never opened");
    }

    private static String usagePayload() {
      return "{\"output\":{},\"usage\":{\"input_tokens\":1,\"output_tokens\":2,"
          + "\"total_tokens\":3}}";
    }

    private void sendEvent(String taskId, String event, String payloadJson) {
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
  }

  private BenchSocket enqueueUpgrade() {
    BenchSocket listener = new BenchSocket();
    server.enqueue(new MockResponse().withWebSocketUpgrade(listener));
    return listener;
  }

  private static AsrSessionParams asrParams() {
    return AsrSessionParams.builder()
        .model("paraformer-realtime-v2")
        .format("pcm")
        .sampleRate(16000)
        .build();
  }

  private long oneRecognizeCycle(AudioService service) throws IOException {
    long start = System.nanoTime();
    RecognitionSession asr = service.asr().createSession(asrParams());
    try {
      asr.start();
      asr.sendAudioFrame(new byte[] {1, 2, 3, 4});
      asr.stop();
      int results = 0;
      for (AsrResult r : asr.results()) {
        results++;
        assertEquals("你好", r.getSentence().getText());
      }
      assertEquals(1, results);
      assertNotNull(asr.getUsage());
    } finally {
      asr.close();
    }
    return System.nanoTime() - start;
  }

  @Test
  void asrRecognizeDefaultReuseVsFreshClientPerCycle() throws Exception {
    enqueueUpgrade();
    for (int i = 0; i < 5; i++) oneRecognizeCycle(audio); // warmup
    List<Long> reusedNanos = new ArrayList<>();
    for (int i = 0; i < ASR_CYCLES; i++) reusedNanos.add(oneRecognizeCycle(audio));
    assertEquals(1, server.getRequestCount(), "default task exhaustion did not reuse socket");

    List<Long> freshNanos = new ArrayList<>();
    for (int i = 0; i < ASR_CYCLES; i++) {
      BenchSocket socket = enqueueUpgrade();
      // Keep construction outside the timed cycle: measure the per-task handshake cost as before.
      try (DashScopeClient fresh =
          DashScopeClient.builder()
              .apiKey("bench-key")
              .baseUrl(server.url("/").toString())
              .wsBaseUrl(server.url("/api-ws/v1/inference").toString())
              .timeout(Duration.ofSeconds(30))
              .maxRetries(0)
              .build()) {
        freshNanos.add(oneRecognizeCycle(fresh.audio()));
        socket.awaitOpen();
      }
    }
    assertEquals(ASR_CYCLES + 1, server.getRequestCount());
    report("asr createSession, default client-level reuse", reusedNanos);
    report("asr createSession, fresh client/socket per task", freshNanos);
  }

  @Test
  void httpKeepAliveVsNoReuse() throws Exception {
    ChatCompletionCreateParams params =
        ChatCompletionCreateParams.builder()
            .model("qwen-plus")
            .messages(Collections.singletonList(Message.user("你好")))
            .build();

    try (com.alibaba.dashscope.DashScopeClient warmClient =
        com.alibaba.dashscope.DashScopeClient.builder()
            .apiKey("bench-key")
            .baseUrl(server.url("/").toString())
            .timeout(Duration.ofSeconds(30))
            .maxRetries(0)
            .build()) {
      for (int i = 0; i < HTTP_WARMUP + HTTP_REQUESTS; i++) {
        server.enqueue(okChat());
      }
      for (int i = 0; i < HTTP_WARMUP; i++) {
        chatOnce(warmClient, params);
      }
      List<Long> keepAliveNanos = new ArrayList<>();
      for (int i = 0; i < HTTP_REQUESTS; i++) {
        keepAliveNanos.add(chatOnce(warmClient, params));
      }
      report("http chat, keep-alive pool", keepAliveNanos);
    }

    // A pool that evicts idle connections immediately forces a fresh TCP handshake per request.
    OkHttpClient noReuseHttp =
        new OkHttpClient.Builder()
            .connectionPool(new ConnectionPool(0, 1, TimeUnit.NANOSECONDS))
            .build();
    try (com.alibaba.dashscope.DashScopeClient coldClient =
        com.alibaba.dashscope.DashScopeClient.builder()
            .apiKey("bench-key")
            .baseUrl(server.url("/").toString())
            .timeout(Duration.ofSeconds(30))
            .maxRetries(0)
            .httpClient(noReuseHttp)
            .build()) {
      for (int i = 0; i < HTTP_REQUESTS; i++) {
        server.enqueue(okChat());
      }
      List<Long> noReuseNanos = new ArrayList<>();
      for (int i = 0; i < HTTP_REQUESTS; i++) {
        noReuseNanos.add(chatOnce(coldClient, params));
      }
      report("http chat, no connection reuse", noReuseNanos);
    }
  }

  @Test
  void concurrentAudioTasksReuseConnectionsAndReleaseResources() throws Exception {
    int connectionCount = 8;
    int rounds = 5;
    CyclicBarrier activeTasks = new CyclicBarrier(connectionCount);
    int expectedPhysicalConnections = connectionCount * 2; // task-failed sockets are never reused
    CountDownLatch closed = new CountDownLatch(expectedPhysicalConnections);
    AtomicReference<Throwable> serverFailure = new AtomicReference<>();
    List<ConcurrentAudioSocket> sockets = new ArrayList<>();
    List<WsConnection> connections = new java.util.concurrent.CopyOnWriteArrayList<>();
    List<WebSocket> clientSockets = new java.util.concurrent.CopyOnWriteArrayList<>();
    List<Thread> readers = new java.util.concurrent.CopyOnWriteArrayList<>();
    List<Future<?>> futures = new ArrayList<>();
    // Observe only these connections, not similarly named threads from other tests.
    Field readerField = WsConnection.class.getDeclaredField("reader");
    readerField.setAccessible(true);
    Field socketField = WsConnection.class.getDeclaredField("socket");
    socketField.setAccessible(true);
    ChannelObserver observer =
        session -> {
          WsConnection connection = AudioTestChannels.physical(session);
          synchronized (connections) {
            if (!connections.contains(connection)) {
              connections.add(connection);
              clientSockets.add((WebSocket) socketField.get(connection));
              Thread reader = (Thread) readerField.get(connection);
              readers.add(reader);
              assertTrue(reader.isAlive(), "reader did not start");
            }
          }
        };
    ExecutorService workers = Executors.newFixedThreadPool(connectionCount);
    boolean workersStopped;
    boolean socketsClosed;
    boolean readersStopped = true;
    try {
      for (int i = 0; i < expectedPhysicalConnections; i++) {
        ConcurrentAudioSocket socket = new ConcurrentAudioSocket(closed, serverFailure);
        sockets.add(socket);
        server.enqueue(new MockResponse().withWebSocketUpgrade(socket));
      }
      for (int i = 0; i < connectionCount; i++) {
        final int index = i;
        futures.add(
            workers.submit(
                () -> {
                  for (int round = 0; round < rounds; round++) {
                    String payload = "connection-" + index + "-round-" + round;
                    try (RecognitionSession asr = audio.asr().createSession(asrParams())) {
                      asr.start();
                      observer.capture(asr);
                      activeTasks.await(10, TimeUnit.SECONDS);
                      asr.sendAudioFrame((payload + "-asr").getBytes(StandardCharsets.UTF_8));
                      asr.stop();
                      List<String> results = new ArrayList<>();
                      for (AsrResult result : asr.results()) {
                        results.add(result.getSentence().getText());
                      }
                      assertEquals(Collections.singletonList(payload + "-asr"), results);
                    }
                    concurrentTtsCycle(activeTasks, payload + "-tts", false, observer);
                    if (round == 2) {
                      concurrentTtsCycle(activeTasks, "fail-" + payload, true, observer);
                    }
                  }
                  return null;
                }));
      }
      for (Future<?> future : futures) {
        future.get(30, TimeUnit.SECONDS);
      }
    } catch (Exception e) {
      if (serverFailure.get() != null) {
        e.addSuppressed(serverFailure.get());
      }
      throw e;
    } finally {
      for (Future<?> future : futures) {
        future.cancel(true);
      }
      workers.shutdownNow();
      transport.close();
      try {
        workersStopped = workers.awaitTermination(10, TimeUnit.SECONDS);
        socketsClosed = closed.await(10, TimeUnit.SECONDS);
      } finally {
        for (int i = 0; i < clientSockets.size(); i++) {
          if (closed.getCount() != 0) {
            clientSockets.get(i).cancel();
          }
        }
        for (Thread reader : readers) {
          reader.join(2000);
          if (reader.isAlive()) {
            readersStopped = false;
            reader.interrupt();
            reader.join(2000);
          }
        }
      }
    }
    assertTrue(workersStopped, "audio workers did not exit");
    assertTrue(socketsClosed, "server did not receive every onClosed callback");
    assertTrue(readersStopped, "WsConnection reader required forced interruption");
    if (serverFailure.get() != null) {
      throw new AssertionError("mock websocket failed", serverFailure.get());
    }
    assertEquals(
        expectedPhysicalConnections,
        server.getRequestCount(),
        "successful tasks reuse; failed tasks require replacement sockets");
    int completedTasks = 0;
    for (ConcurrentAudioSocket socket : sockets) {
      assertEquals(1000, socket.closeCode);
      completedTasks += socket.completedTasks;
      assertNull(socket.taskId, "task still active at close");
    }
    assertEquals(connectionCount * (rounds * 2 + 1), completedTasks);
    for (Thread reader : readers) {
      assertFalse(reader.isAlive(), "WsConnection reader leaked");
    }
  }

  private interface ChannelObserver {
    void capture(Object session) throws Exception;
  }

  private void concurrentTtsCycle(
      CyclicBarrier activeTasks, String payload, boolean fail, ChannelObserver observer)
      throws Exception {
    try (SynthesisSession tts =
        audio
            .tts()
            .createSession(
                TtsSessionParams.builder()
                    .model("cosyvoice-v2")
                    .voice("longxiaochun")
                    .format("pcm")
                    .build())) {
      tts.start();
      observer.capture(tts);
      activeTasks.await(10, TimeUnit.SECONDS);
      tts.sendText(payload);
      if (fail) {
        ApiStatusException error = assertThrows(ApiStatusException.class, tts::stop);
        assertEquals("BenchFailure", error.getCode());
        assertEquals(payload, error.getMessage());
        assertEquals(tts.getTaskId(), error.getRequestId());
      } else {
        tts.stop();
        List<byte[]> chunks = new ArrayList<>();
        for (byte[] chunk : tts.audioChunks()) {
          chunks.add(chunk);
        }
        assertEquals(1, chunks.size());
        assertArrayEquals(payload.getBytes(StandardCharsets.UTF_8), chunks.get(0));
      }
    }
  }

  private static final class ConcurrentAudioSocket extends WebSocketListener {
    private final CountDownLatch closed;
    private final AtomicReference<Throwable> failure;
    private volatile int closeCode = -1;
    private String taskId;
    private String function;
    private String payload;
    private int completedTasks;

    ConcurrentAudioSocket(CountDownLatch closed, AtomicReference<Throwable> failure) {
      this.closed = closed;
      this.failure = failure;
    }

    @Override
    public void onMessage(WebSocket webSocket, String text) {
      try {
        JsonNode frame = MAPPER.readTree(text);
        String action = frame.path("header").path("action").asText();
        String id = frame.path("header").path("task_id").asText();
        if ("run-task".equals(action)) {
          assertNull(taskId, "overlapping tasks on one connection");
          taskId = id;
          function = frame.path("payload").path("function").asText();
          assertTrue("recognition".equals(function) || "SpeechSynthesizer".equals(function));
          send(webSocket, event("task-started"));
          return;
        }
        assertEquals(taskId, id);
        if ("continue-task".equals(action)) {
          assertEquals("SpeechSynthesizer", function);
          assertNull(payload, "duplicate text payload");
          payload = frame.path("payload").path("input").path("text").asText();
          assertFalse(payload.isEmpty());
          return;
        }
        assertEquals("finish-task", action);
        assertNotNull(payload, "task finished without payload");
        if (payload.startsWith("fail-")) {
          ObjectNode failed = event("task-failed");
          ((ObjectNode) failed.get("header"))
              .put("error_code", "BenchFailure")
              .put("error_message", payload);
          send(webSocket, failed);
        } else {
          if ("recognition".equals(function)) {
            ObjectNode result = event("result-generated");
            ((ObjectNode) result.get("payload"))
                .putObject("output")
                .putObject("sentence")
                .put("text", payload)
                .put("begin_time", 0)
                .put("end_time", 100)
                .put("sentence_end", true);
            send(webSocket, result);
          } else {
            assertTrue(webSocket.send(ByteString.encodeUtf8(payload)), "binary send rejected");
          }
          send(webSocket, event("task-finished"));
        }
        completedTasks++;
        taskId = null;
        payload = null;
      } catch (IOException | RuntimeException | AssertionError e) {
        failure.compareAndSet(null, e);
        webSocket.close(1011, "mock failure");
      }
    }

    @Override
    public void onMessage(WebSocket webSocket, ByteString bytes) {
      try {
        assertNotNull(taskId);
        assertEquals("recognition", function);
        assertNull(payload, "duplicate audio payload");
        payload = bytes.utf8();
      } catch (RuntimeException | AssertionError e) {
        failure.compareAndSet(null, e);
        webSocket.close(1011, "mock failure");
      }
    }

    private ObjectNode event(String event) {
      ObjectNode frame = MAPPER.createObjectNode();
      frame.putObject("header").put("task_id", taskId).put("event", event);
      frame.putObject("payload");
      return frame;
    }

    private void send(WebSocket webSocket, ObjectNode frame) {
      assertTrue(webSocket.send(frame.toString()), "event send rejected");
    }

    @Override
    public void onClosing(WebSocket webSocket, int code, String reason) {
      webSocket.close(code, reason);
    }

    @Override
    public void onClosed(WebSocket webSocket, int code, String reason) {
      closeCode = code;
      closed.countDown();
    }

    @Override
    public void onFailure(WebSocket webSocket, Throwable t, okhttp3.Response response) {
      failure.compareAndSet(null, t);
    }
  }

  private static long chatOnce(
      com.alibaba.dashscope.DashScopeClient client, ChatCompletionCreateParams params) {
    long start = System.nanoTime();
    assertEquals("你好", client.chat().completions().create(params).outputText());
    return System.nanoTime() - start;
  }

  private static MockResponse okChat() {
    return new MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody(CHAT_JSON);
  }

  @Test
  void ttsDownlinkThroughputOverDefaultReusedConnection() throws Exception {
    BenchSocket socket = enqueueUpgrade();
    // Warmup includes the first lazy acquisition.
    runTtsAndDrain();
    socket.awaitOpen();
    long start = System.nanoTime();
    long bytes = runTtsAndDrain();
    double seconds = (System.nanoTime() - start) / 1e9;
    double mb = bytes / 1024.0 / 1024.0;
    assertEquals(1, server.getRequestCount(), "downlink tasks must reuse the warmed socket");
    System.out.println(
        String.format(
            Locale.ROOT,
            "[PERF] tts downlink over default reused connection: %.1f MB in %.3f s = %.1f MB/s",
            mb,
            seconds,
            mb / seconds));
  }

  private long runTtsAndDrain() throws IOException {
    try (SynthesisSession tts =
        audio
            .tts()
            .createSession(
                TtsSessionParams.builder()
                    .model("cosyvoice-v2")
                    .voice("longxiaochun")
                    .format("mp3")
                    .build())) {
      tts.start();
      tts.sendText("吞吐基准");
      tts.flush();
      long bytes = 0;
      int chunks = 0;
      for (byte[] chunk : tts.audioChunks()) {
        bytes += chunk.length;
        chunks++;
      }
      assertEquals(TTS_CHUNKS, chunks);
      assertEquals((long) TTS_CHUNKS * TTS_CHUNK_BYTES, bytes);
      assertNotNull(tts.getUsage());
      return bytes;
    }
  }

  private static void report(String label, List<Long> nanos) {
    long[] sorted = nanos.stream().mapToLong(Long::longValue).sorted().toArray();
    double avgMs = Arrays.stream(sorted).average().orElse(0) / 1e6;
    double p50Ms = percentileMs(sorted, 0.50);
    double p99Ms = percentileMs(sorted, 0.99);
    double minMs = sorted[0] / 1e6;
    System.out.println(
        String.format(
            Locale.ROOT,
            "[PERF] %s: n=%d avg=%.3f ms p50=%.3f ms p99=%.3f ms min=%.3f ms",
            label,
            sorted.length,
            avgMs,
            p50Ms,
            p99Ms,
            minMs));
  }

  /**
   * Nearest-rank percentile: the smallest sample whose cumulative share reaches {@code q}. The
   * previous index cast reported the maximum at n=100 for p99, inflating the tail.
   */
  private static double percentileMs(long[] sorted, double q) {
    int rank = (int) Math.ceil(q * sorted.length);
    return sorted[Math.max(0, Math.min(sorted.length - 1, rank - 1))] / 1e6;
  }
}
