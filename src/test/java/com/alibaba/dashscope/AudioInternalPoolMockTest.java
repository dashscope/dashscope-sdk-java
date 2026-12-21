// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.*;

import com.alibaba.dashscope.resources.audio.RecognitionListener;
import com.alibaba.dashscope.resources.audio.RecognitionSession;
import com.alibaba.dashscope.resources.audio.SynthesisListener;
import com.alibaba.dashscope.resources.audio.SynthesisSession;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.ws.WsCloseInfo;
import com.alibaba.dashscope.transport.ws.WsConnectionInfo;
import com.alibaba.dashscope.types.audio.AsrResult;
import com.alibaba.dashscope.types.audio.AsrSessionParams;
import com.alibaba.dashscope.types.audio.TtsSessionParams;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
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
import org.junit.jupiter.api.Timeout;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
@SetEnvironmentVariable(key = "DASHSCOPE_HTTP_MAX_KEEPALIVE_CONNECTIONS", value = "64")
@SetEnvironmentVariable(key = "DASHSCOPE_HTTP_KEEPALIVE_EXPIRY", value = "600")
@Timeout(20)
class AudioInternalPoolMockTest {
  private static final Duration WAIT = Duration.ofSeconds(3);
  private MockWebServer server;
  private DashScopeClient client;
  private final AtomicInteger upgrades = new AtomicInteger();
  private final AtomicBoolean failNextFinish = new AtomicBoolean();
  private final AtomicBoolean closeNextFinish = new AtomicBoolean();
  private final List<String> taskIds = new CopyOnWriteArrayList<>();
  private final BlockingQueue<WsCloseInfo> closes = new ArrayBlockingQueue<>(100);

  @BeforeEach
  void setUp() throws Exception {
    server = new MockWebServer();
    server.setDispatcher(
        new Dispatcher() {
          @Override
          public MockResponse dispatch(RecordedRequest request) {
            upgrades.incrementAndGet();
            return new MockResponse().withWebSocketUpgrade(new Peer());
          }
        });
    server.start();
    client =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .wsBaseUrl(server.url("/ws").toString())
            .timeout(WAIT)
            .maxRetries(0)
            .onClose(closes::add)
            .build();
  }

  @AfterEach
  void tearDown() throws Exception {
    client.close();
    server.shutdown();
  }

  @Test
  void audioFactoriesDoNotExposeCallerManagedConnections() {
    for (java.lang.reflect.Method method : DashScopeClient.class.getMethods()) {
      assertNotEquals("wsConnection", method.getName());
    }
    for (Class<?> service :
        new Class<?>[] {
          com.alibaba.dashscope.resources.audio.AsrService.class,
          com.alibaba.dashscope.resources.audio.TtsService.class,
          com.alibaba.dashscope.resources.tingwu.TingWuService.class
        }) {
      for (java.lang.reflect.Method method : service.getMethods()) {
        for (Class<?> parameter : method.getParameterTypes()) {
          assertNotEquals(com.alibaba.dashscope.transport.ws.WsConnection.class, parameter);
        }
      }
    }
  }

  @Test
  void defaultListenersReuseOnePhysicalConnectionAcrossAsrAndTtsSessions() {
    List<String> connectionIds = new ArrayList<>();
    for (int round = 0; round < 3; round++) {
      Probe asr = new Probe();
      try (RecognitionSession session = asr()) {
        session.setListener(asr);
        session.start();
        session.sendAudioFrame(new byte[] {1, 2});
        session.stop();
        assertTrue(session.awaitCompletion(WAIT));
        assertNull(asr.failure);
        assertEquals(1, asr.completions);
        assertEquals(java.util.Collections.singletonList("recognized"), asr.texts);
        connectionIds.add(asr.connectionId);
      }
      Probe tts = new Probe();
      try (SynthesisSession session = tts()) {
        session.setListener(tts);
        session.start();
        session.sendText("hello");
        session.stop();
        assertTrue(session.awaitCompletion(WAIT));
        assertNull(tts.failure);
        assertEquals(1, tts.completions);
        assertEquals(1, tts.audio.size());
        assertArrayEquals("hello".getBytes(StandardCharsets.UTF_8), tts.audio.get(0));
        connectionIds.add(tts.connectionId);
      }
    }
    assertEquals(1, upgrades.get(), "default sessions performed repeated physical handshakes");
    assertNotNull(connectionIds.get(0));
    assertTrue(connectionIds.stream().allMatch(connectionIds.get(0)::equals));
    assertEquals(6, taskIds.stream().distinct().count());
  }

  @Test
  void defaultPullConsumersReturnConnectionsAfterAllResultsAreConsumed() {
    for (int round = 0; round < 3; round++) {
      try (RecognitionSession session = asr()) {
        session.start();
        session.stop();
        List<String> results = new ArrayList<>();
        for (AsrResult result : session.results()) {
          results.add(result.getSentence().getText());
        }
        assertEquals(java.util.Collections.singletonList("recognized"), results);
      }
      try (SynthesisSession session = tts()) {
        session.start();
        session.sendText("hello");
        session.stop();
        List<byte[]> chunks = new ArrayList<>();
        for (byte[] chunk : session.audioChunks()) chunks.add(chunk);
        assertEquals(1, chunks.size());
        assertArrayEquals("hello".getBytes(StandardCharsets.UTF_8), chunks.get(0));
      }
    }
    assertEquals(1, upgrades.get());
    assertEquals(6, taskIds.stream().distinct().count());
  }

  @Test
  void closingCompletedSessionDoesNotCloseNextSessionsLease() {
    SynthesisSession old = tts();
    try {
      Probe first = new Probe();
      old.setListener(first);
      old.start();
      old.sendText("first");
      old.stop();
      assertTrue(old.awaitCompletion(WAIT));
      Probe second = new Probe();
      try (SynthesisSession current = tts()) {
        current.setListener(second);
        current.start();
        old.close();
        current.sendText("second");
        current.stop();
        assertTrue(current.awaitCompletion(WAIT));
        assertNull(second.failure);
        assertEquals(1, second.completions);
        assertEquals(1, second.audio.size());
        assertArrayEquals("second".getBytes(StandardCharsets.UTF_8), second.audio.get(0));
        assertEquals(first.connectionId, second.connectionId);
        assertEquals(1, upgrades.get());
      }
    } finally {
      old.close();
    }
  }

  @Test
  void simultaneousDefaultSessionsHaveExclusiveBinaryConnections() {
    Probe first = new Probe();
    Probe second = new Probe();
    try (SynthesisSession one = tts();
        SynthesisSession two = tts()) {
      one.setListener(first);
      two.setListener(second);
      one.start();
      two.start();
      one.sendText("first");
      two.sendText("second");
      one.stop();
      two.stop();
      assertTrue(one.awaitCompletion(WAIT));
      assertTrue(two.awaitCompletion(WAIT));
      assertNull(first.failure);
      assertNull(second.failure);
      assertNotEquals(first.connectionId, second.connectionId);
      assertEquals(1, first.audio.size());
      assertEquals(1, second.audio.size());
      assertArrayEquals("first".getBytes(StandardCharsets.UTF_8), first.audio.get(0));
      assertArrayEquals("second".getBytes(StandardCharsets.UTF_8), second.audio.get(0));
      assertEquals(2, upgrades.get());
    }
    Probe next = new Probe();
    try (SynthesisSession session = tts()) {
      session.setListener(next);
      session.start();
      session.sendText("third");
      session.stop();
      assertTrue(session.awaitCompletion(WAIT));
      assertNull(next.failure);
      assertTrue(
          first.connectionId.equals(next.connectionId)
              || second.connectionId.equals(next.connectionId));
      assertEquals(2, upgrades.get(), "returned exclusive connections were not reused");
    }
  }

  @Test
  @Timeout(120)
  void highConcurrencyMixedListenersReuseConnectionsWithoutCrossTalk() throws Exception {
    runMixedStress(32, 24, true, false);
    runMixedStress(64, 8, true, false);
  }

  @Test
  @Timeout(120)
  void highConcurrencyMixedPullConsumersReuseConnectionsWithoutCrossTalk() throws Exception {
    runMixedStress(32, 24, false, false);
  }

  @Test
  @Timeout(120)
  void highConcurrencyBusinessFailuresNeverReturnPoisonedConnections() throws Exception {
    runMixedStress(32, 24, true, true);
  }

  private void runMixedStress(int concurrency, int rounds, boolean listener, boolean faults)
      throws Exception {
    int total = concurrency * rounds;
    int before = upgrades.get();
    BlockingQueue<WsCloseInfo> terminated = new ArrayBlockingQueue<>(total + concurrency);
    AtomicReference<Throwable> peerFailure = new AtomicReference<>();
    Set<String> seenTasks = ConcurrentHashMap.newKeySet();
    Set<String> seenPhysical = ConcurrentHashMap.newKeySet();
    Set<String> activePhysical = ConcurrentHashMap.newKeySet();
    Set<String> poisoned = ConcurrentHashMap.newKeySet();
    AtomicInteger reused = new AtomicInteger();
    AtomicInteger rejected = new AtomicInteger();
    server.setDispatcher(
        new Dispatcher() {
          @Override
          public MockResponse dispatch(RecordedRequest request) {
            upgrades.incrementAndGet();
            return new MockResponse().withWebSocketUpgrade(new StressPeer(seenTasks, peerFailure));
          }
        });
    client.close();
    client =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .wsBaseUrl(server.url("/ws").toString())
            .timeout(Duration.ofSeconds(10))
            .maxRetries(0)
            .onClose(terminated::add)
            .build();
    CyclicBarrier acquired =
        new CyclicBarrier(
            concurrency,
            () -> {
              assertEquals(
                  concurrency, activePhysical.size(), "concurrent tasks shared a physical socket");
              activePhysical.clear();
            });
    ExecutorService executor = Executors.newFixedThreadPool(concurrency);
    List<Future<?>> work = new ArrayList<>();
    try {
      for (int worker = 0; worker < concurrency; worker++) {
        final int index = worker;
        work.add(
            executor.submit(
                () -> {
                  Runnable previousClose = () -> {};
                  try {
                    for (int round = 0; round < rounds; round++) {
                      boolean recognition = ((index + round) & 1) == 0;
                      boolean fail = faults && (index * rounds + round) % 7 == 0;
                      String token = (fail ? "FAIL:" : "") + "task-" + index + "-" + round;
                      byte[] bytes = token.getBytes(StandardCharsets.UTF_8);
                      int split = bytes.length / 2;
                      byte[] first = Arrays.copyOfRange(bytes, 0, split);
                      byte[] second = Arrays.copyOfRange(bytes, split, bytes.length);
                      Probe probe = new Probe();
                      RecognitionSession recognitionSession = recognition ? asr() : null;
                      SynthesisSession synthesisSession = recognition ? null : tts();
                      Object session = recognition ? recognitionSession : synthesisSession;
                      Runnable close =
                          recognition ? recognitionSession::close : synthesisSession::close;
                      Runnable abort =
                          recognition
                              ? recognitionSession::forceClose
                              : synthesisSession::forceClose;
                      try {
                        if (recognition) {
                          if (listener) recognitionSession.setListener(probe);
                          recognitionSession.start();
                        } else {
                          if (listener) synthesisSession.setListener(probe);
                          synthesisSession.start();
                        }
                        String physical =
                            AudioTestChannels.channel(session).connectionInfo().getConnectionId();
                        assertFalse(
                            poisoned.contains(physical), "a failed connection was leased again");
                        assertTrue(
                            activePhysical.add(physical), "one socket served overlapping tasks");
                        if (!seenPhysical.add(physical)) reused.incrementAndGet();
                        if (listener) {
                          assertTrue(probe.connected.await(10, TimeUnit.SECONDS));
                          assertEquals(physical, probe.connectionId);
                        }
                        acquired.await(10, TimeUnit.SECONDS);
                        previousClose.run();
                        if (recognition) {
                          recognitionSession.sendAudioFrame(first);
                          recognitionSession.sendAudioFrame(second);
                        } else {
                          synthesisSession.sendText(new String(first, StandardCharsets.UTF_8));
                          synthesisSession.sendText(new String(second, StandardCharsets.UTF_8));
                        }
                        Runnable stop =
                            recognition ? recognitionSession::stop : synthesisSession::stop;
                        RuntimeException stopping =
                            fail ? assertThrows(RuntimeException.class, stop::run) : null;
                        if (!fail) stop.run();
                        if (listener) {
                          assertTrue(
                              recognition
                                  ? recognitionSession.awaitCompletion(Duration.ofSeconds(10))
                                  : synthesisSession.awaitCompletion(Duration.ofSeconds(10)));
                          if (fail) {
                            assertSame(stopping, probe.failure);
                            assertEquals(
                                "DecodingError",
                                assertInstanceOf(
                                        com.alibaba.dashscope.errors.DashScopeException.class,
                                        probe.failure)
                                    .getCode());
                            assertEquals(0, probe.completions);
                            assertTrue(poisoned.add(physical), "failed physical socket was reused");
                            rejected.incrementAndGet();
                          } else {
                            assertNull(probe.failure);
                            assertEquals(1, probe.completions);
                            if (recognition) {
                              assertEquals(java.util.Collections.singletonList(token), probe.texts);
                            } else {
                              assertEquals(2, probe.audio.size());
                              assertArrayEquals(first, probe.audio.get(0));
                              assertArrayEquals(second, probe.audio.get(1));
                            }
                          }
                        } else if (recognition) {
                          List<String> text = new ArrayList<>();
                          for (AsrResult result : recognitionSession.results())
                            text.add(result.getSentence().getText());
                          assertEquals(java.util.Collections.singletonList(token), text);
                        } else {
                          List<byte[]> chunks = new ArrayList<>();
                          for (byte[] chunk : synthesisSession.audioChunks()) chunks.add(chunk);
                          assertEquals(2, chunks.size());
                          assertArrayEquals(first, chunks.get(0));
                          assertArrayEquals(second, chunks.get(1));
                        }
                        previousClose = (round & 1) == 0 ? abort : close;
                      } catch (Throwable failure) {
                        abort.run();
                        throw failure;
                      }
                    }
                    return null;
                  } finally {
                    previousClose.run();
                  }
                }));
      }
      for (Future<?> task : work) task.get(90, TimeUnit.SECONDS);
    } finally {
      executor.shutdownNow();
      assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
    }
    assertNull(peerFailure.get(), "server observed a task ownership violation");
    assertEquals(total, seenTasks.size());
    assertTrue(reused.get() > 0, "completed tasks never reused a physical socket");
    assertEquals(faults ? (total + 6) / 7 : 0, rejected.get());
    int physicalCount = upgrades.get() - before;
    assertEquals(physicalCount, seenPhysical.size());
    if (faults) {
      assertTrue(physicalCount >= concurrency);
      assertTrue(physicalCount < total);
    } else {
      assertEquals(concurrency, physicalCount, "successful tasks opened unnecessary sockets");
    }
    client.close();
    Set<String> closed = new java.util.HashSet<>();
    for (int i = 0; i < physicalCount; i++) {
      WsCloseInfo info = terminated.poll(10, TimeUnit.SECONDS);
      assertNotNull(info, "root shutdown leaked a physical connection");
      assertTrue(
          closed.add(info.getConnectionInfo().getConnectionId()),
          "duplicate physical close callback");
    }
    assertEquals(seenPhysical, closed);
    assertTrue(terminated.isEmpty());
    System.out.println(
        "[STRESS] concurrency="
            + concurrency
            + " rounds="
            + rounds
            + " listener="
            + listener
            + " tasks="
            + total
            + " failed="
            + rejected.get()
            + " handshakes="
            + physicalCount
            + " reused="
            + reused.get()
            + " physicalCloses="
            + closed.size());
  }

  @Test
  void completionCallbackMustExitBeforeConnectionIsReturned() throws Exception {
    CountDownLatch entered = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    Probe blocked = new Probe();
    blocked.completeAction =
        () -> {
          entered.countDown();
          await(release);
        };
    try (SynthesisSession old = tts()) {
      old.setListener(blocked);
      old.start();
      old.sendText("blocked");
      old.stop();
      try {
        assertTrue(entered.await(3, TimeUnit.SECONDS));
        assertFalse(old.awaitCompletion(Duration.ZERO));
        Probe next = new Probe();
        try (SynthesisSession current = tts()) {
          current.setListener(next);
          current.start();
          current.sendText("next");
          current.stop();
          assertTrue(current.awaitCompletion(WAIT));
          assertNull(next.failure);
          assertNotEquals(blocked.connectionId, next.connectionId);
          assertEquals(2, upgrades.get());
        }
      } finally {
        release.countDown();
      }
      assertTrue(old.awaitCompletion(WAIT));
      assertNull(blocked.failure);
    }
  }

  @Test
  void pullResultsKeepLeaseUntilExhaustionWithoutRequiringSessionClose() {
    try (SynthesisSession old = tts();
        SynthesisSession other = tts()) {
      old.start();
      old.sendText("old");
      old.stop();
      other.start();
      assertEquals(2, upgrades.get(), "unconsumed task data was released early");
      List<byte[]> oldAudio = new ArrayList<>();
      for (byte[] chunk : old.audioChunks()) oldAudio.add(chunk);
      assertEquals(1, oldAudio.size());
      assertArrayEquals("old".getBytes(StandardCharsets.UTF_8), oldAudio.get(0));
      try (SynthesisSession current = tts()) {
        current.start();
        assertEquals(2, upgrades.get(), "stream exhaustion did not return the lease");
        old.close();
        current.sendText("current");
        current.stop();
        List<byte[]> audio = new ArrayList<>();
        for (byte[] chunk : current.audioChunks()) audio.add(chunk);
        assertEquals(1, audio.size());
        assertArrayEquals("current".getBytes(StandardCharsets.UTF_8), audio.get(0));
      }
      other.sendText("other");
      other.stop();
      List<byte[]> otherAudio = new ArrayList<>();
      for (byte[] chunk : other.audioChunks()) otherAudio.add(chunk);
      assertEquals(1, otherAudio.size());
      assertArrayEquals("other".getBytes(StandardCharsets.UTF_8), otherAudio.get(0));
    }
  }

  @Test
  void failedTaskCannotReturnSocketForTheNextDefaultSession() {
    Probe failed = new Probe();
    failNextFinish.set(true);
    try (RecognitionSession session = asr()) {
      session.setListener(failed);
      session.start();
      assertThrows(RuntimeException.class, session::stop);
      assertTrue(session.awaitCompletion(WAIT));
      assertNotNull(failed.failure);
      assertEquals(0, failed.completions);
    }
    Probe successful = new Probe();
    try (RecognitionSession session = asr()) {
      session.setListener(successful);
      session.start();
      session.stop();
      assertTrue(session.awaitCompletion(WAIT));
      assertNull(successful.failure);
      assertEquals(1, successful.completions);
    }
    assertNotEquals(failed.connectionId, successful.connectionId);
    assertEquals(2, upgrades.get());
  }

  @Test
  void failedTtsTaskIsReplacedBeforeItsSessionIsExplicitlyClosed() {
    for (boolean peerClose : new boolean[] {false, true}) {
      Probe failed = new Probe();
      try (SynthesisSession old = tts()) {
        old.setListener(failed);
        old.start();
        old.sendText("failed");
        int physicalConnections = upgrades.get();
        if (peerClose) closeNextFinish.set(true);
        else failNextFinish.set(true);
        assertThrows(RuntimeException.class, old::stop);
        assertTrue(old.awaitCompletion(WAIT));
        assertNotNull(failed.failure);
        assertEquals(0, failed.completions);
        Probe next = new Probe();
        try (SynthesisSession current = tts()) {
          current.setListener(next);
          current.start();
          old.close();
          current.sendText("replacement");
          current.stop();
          assertTrue(current.awaitCompletion(WAIT));
          assertNull(next.failure);
          assertEquals(1, next.completions);
          assertEquals(1, next.audio.size());
          assertArrayEquals("replacement".getBytes(StandardCharsets.UTF_8), next.audio.get(0));
          assertEquals(physicalConnections + 1, upgrades.get());
        }
      }
    }
  }

  @Test
  void poolReturnDoesNotReportPhysicalCloseButRootShutdownDoes() throws Exception {
    Probe probe = new Probe();
    try (SynthesisSession session = tts()) {
      session.setListener(probe);
      session.start();
      session.sendText("complete");
      session.stop();
      assertTrue(session.awaitCompletion(WAIT));
      assertNull(probe.failure);
    }
    assertNull(closes.poll(100, TimeUnit.MILLISECONDS), "pool return reported physical close");
    client.close();
    WsCloseInfo close = closes.poll(3, TimeUnit.SECONDS);
    assertNotNull(close);
    assertEquals(probe.connectionId, close.getConnectionInfo().getConnectionId());
    assertTrue(close.isClean());
    assertEquals(Integer.valueOf(1000), close.getCode());
    assertNull(close.getFailure());
    client.close();
    assertNull(closes.poll(100, TimeUnit.MILLISECONDS));
  }

  @Test
  void currentSessionCloseIsGracefulAndForceCloseIsImmediate() throws Exception {
    for (boolean synthesis : new boolean[] {false, true}) {
      for (boolean force : new boolean[] {false, true}) {
        Probe probe = new Probe();
        if (synthesis) {
          try (SynthesisSession session = tts()) {
            session.setListener(probe);
            session.start();
            assertTrue(probe.connected.await(3, TimeUnit.SECONDS));
            if (force) session.forceClose();
            else session.close();
            assertTrue(session.awaitCompletion(WAIT));
            session.forceClose();
          }
        } else {
          try (RecognitionSession session = asr()) {
            session.setListener(probe);
            session.start();
            assertTrue(probe.connected.await(3, TimeUnit.SECONDS));
            if (force) session.forceClose();
            else session.close();
            assertTrue(session.awaitCompletion(WAIT));
            session.forceClose();
          }
        }
        WsCloseInfo close = closes.poll(3, TimeUnit.SECONDS);
        assertNotNull(close);
        assertEquals(probe.connectionId, close.getConnectionInfo().getConnectionId());
        assertEquals(!force, close.isClean());
        if (force) {
          assertNull(close.getCode());
          assertInstanceOf(
              com.alibaba.dashscope.errors.ApiConnectionException.class, close.getFailure());
        } else {
          assertEquals(Integer.valueOf(1000), close.getCode());
          assertNull(close.getFailure());
        }
        assertEquals(0, probe.completions);
        assertNull(probe.failure);
        assertNull(closes.poll(100, TimeUnit.MILLISECONDS));
      }
    }
    assertEquals(4, upgrades.get());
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
                .build());
  }

  private SynthesisSession tts() {
    return client
        .audio()
        .tts()
        .createSession(
            TtsSessionParams.builder().model("cosyvoice-v2").voice("longxiaochun").build());
  }

  private static void await(CountDownLatch latch) {
    try {
      assertTrue(latch.await(5, TimeUnit.SECONDS), "test callback was not released");
    } catch (InterruptedException cause) {
      Thread.currentThread().interrupt();
      throw new AssertionError(cause);
    }
  }

  private static final class Probe implements RecognitionListener, SynthesisListener {
    final CountDownLatch connected = new CountDownLatch(1);
    volatile String connectionId;
    final List<String> texts = new CopyOnWriteArrayList<>();
    final List<byte[]> audio = new CopyOnWriteArrayList<>();
    volatile Throwable failure;
    volatile int completions;
    Runnable completeAction = () -> {};

    @Override
    public void onConnected(WsConnectionInfo info) {
      connectionId = info.getConnectionId();
      connected.countDown();
    }

    @Override
    public void onResult(AsrResult result) {
      texts.add(result.getSentence().getText());
    }

    @Override
    public void onAudio(byte[] chunk) {
      audio.add(chunk);
    }

    @Override
    public void onComplete() {
      completions++;
      completeAction.run();
    }

    @Override
    public void onError(Throwable cause) {
      failure = cause;
    }
  }

  private static final class StressPeer extends WebSocketListener {
    private final Set<String> tasks;
    private final AtomicReference<Throwable> invariantFailure;
    private final ByteArrayOutputStream input = new ByteArrayOutputStream();
    private String taskId;
    private boolean synthesis;
    private boolean poisoned;

    StressPeer(Set<String> tasks, AtomicReference<Throwable> invariantFailure) {
      this.tasks = tasks;
      this.invariantFailure = invariantFailure;
    }

    @Override
    public void onMessage(WebSocket socket, String text) {
      try {
        JsonNode frame = JsonSupport.readTree(text);
        String action = frame.path("header").path("action").asText();
        String id = frame.path("header").path("task_id").asText();
        if ("run-task".equals(action)) {
          assertFalse(poisoned, "run-task arrived on a failed physical connection");
          assertNull(taskId, "two tasks overlap on one physical socket");
          assertFalse(id.isEmpty());
          assertTrue(tasks.add(id), "task ID was reused across leases");
          taskId = id;
          synthesis = "tts".equals(frame.path("payload").path("task").asText());
          input.reset();
          send(socket, "task-started", "{}");
        } else {
          assertEquals(taskId, id, "continuation belongs to another task");
          if ("continue-task".equals(action)) {
            assertTrue(synthesis);
            byte[] chunk =
                frame
                    .path("payload")
                    .path("input")
                    .path("text")
                    .asText()
                    .getBytes(StandardCharsets.UTF_8);
            input.write(chunk, 0, chunk.length);
            assertTrue(socket.send(ByteString.of(chunk)));
          } else if ("finish-task".equals(action)) {
            String token = new String(input.toByteArray(), StandardCharsets.UTF_8);
            if (token.startsWith("FAIL:")) {
              poisoned = true;
              assertTrue(
                  socket.send(
                      "{\"header\":{\"event\":\"task-failed\",\"task_id\":\""
                          + taskId
                          + "\",\"error_code\":\"DecodingError\",\"error_message\":\"stress"
                          + " rejection\"},\"payload\":{}}"));
            } else {
              if (!synthesis) {
                send(
                    socket,
                    "result-generated",
                    "{\"output\":{\"sentence\":{\"text\":\""
                        + token
                        + "\",\"sentence_end\":true}}}");
              }
              send(socket, "task-finished", "{}");
            }
            taskId = null;
          } else {
            fail("unexpected stress protocol action: " + action);
          }
        }
      } catch (Throwable failure) {
        invariantFailure.compareAndSet(null, failure);
        socket.cancel();
      }
    }

    @Override
    public void onMessage(WebSocket socket, ByteString bytes) {
      try {
        assertNotNull(taskId, "audio has no active task owner");
        assertFalse(synthesis, "ASR binary input arrived on a TTS task");
        byte[] chunk = bytes.toByteArray();
        input.write(chunk, 0, chunk.length);
      } catch (Throwable failure) {
        invariantFailure.compareAndSet(null, failure);
        socket.cancel();
      }
    }

    private void send(WebSocket socket, String event, String payload) {
      assertTrue(
          socket.send(
              "{\"header\":{\"event\":\""
                  + event
                  + "\",\"task_id\":\""
                  + taskId
                  + "\"},\"payload\":"
                  + payload
                  + "}"));
    }

    @Override
    public void onClosing(WebSocket socket, int code, String reason) {
      socket.close(code, reason);
    }
  }

  private final class Peer extends WebSocketListener {
    private String taskId;
    private boolean synthesis;

    @Override
    public void onMessage(WebSocket socket, String text) {
      JsonNode frame;
      try {
        frame = JsonSupport.mapper().readTree(text);
      } catch (java.io.IOException cause) {
        throw new AssertionError(cause);
      }
      String action = frame.path("header").path("action").asText();
      if ("run-task".equals(action)) {
        taskId = frame.path("header").path("task_id").asText();
        taskIds.add(taskId);
        synthesis = "tts".equals(frame.path("payload").path("task").asText());
        send(socket, "task-started", "{}");
      } else if ("continue-task".equals(action) && synthesis) {
        if (!taskId.equals(frame.path("header").path("task_id").asText())) {
          socket.close(1002, "wrong continuation task");
          return;
        }
        String input = frame.path("payload").path("input").path("text").asText();
        socket.send(ByteString.encodeUtf8(input));
      } else if ("finish-task".equals(action)) {
        if (!taskId.equals(frame.path("header").path("task_id").asText())) {
          socket.close(1002, "wrong finish task");
          return;
        }
        if (closeNextFinish.compareAndSet(true, false)) {
          socket.close(1011, "server failure");
        } else if (failNextFinish.compareAndSet(true, false)) {
          socket.send(
              "{\"header\":{\"event\":\"task-failed\",\"task_id\":\""
                  + taskId
                  + "\",\"error_code\":\"DecodingError\",\"error_message\":\"decode"
                  + " failed\"},\"payload\":{}}");
        } else {
          if (!synthesis) {
            send(
                socket,
                "result-generated",
                "{\"output\":{\"sentence\":{\"text\":\"recognized\",\"sentence_end\":true}}}");
          }
          send(socket, "task-finished", "{\"output\":{}}");
        }
      }
    }

    private void send(WebSocket socket, String event, String payload) {
      socket.send(
          "{\"header\":{\"event\":\""
              + event
              + "\",\"task_id\":\""
              + taskId
              + "\"},\"payload\":"
              + payload
              + "}");
    }

    @Override
    public void onClosing(WebSocket socket, int code, String reason) {
      socket.close(code, reason);
    }
  }
}
