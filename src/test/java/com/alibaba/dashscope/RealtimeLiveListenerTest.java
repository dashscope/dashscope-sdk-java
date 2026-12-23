// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.*;

import com.alibaba.dashscope.errors.ApiConnectionException;
import com.alibaba.dashscope.errors.ApiTimeoutException;
import com.alibaba.dashscope.errors.SdkException;
import com.alibaba.dashscope.resources.audio.QwenLiveListener;
import com.alibaba.dashscope.resources.audio.QwenLiveSession;
import com.alibaba.dashscope.resources.audio.RealtimeListener;
import com.alibaba.dashscope.resources.audio.RealtimeSession;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.ws.WsCloseInfo;
import com.alibaba.dashscope.transport.ws.WsConnectionInfo;
import com.alibaba.dashscope.types.audio.QwenLiveEvent;
import com.alibaba.dashscope.types.audio.QwenLiveParams;
import com.alibaba.dashscope.types.audio.RealtimeEvent;
import com.alibaba.dashscope.types.audio.RealtimeParams;
import com.fasterxml.jackson.databind.JsonNode;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.SocketPolicy;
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
@ClearEnvironmentVariable(key = "DASHSCOPE_WEBSOCKET_OMNI_BASE_URL")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
@Timeout(30)
class RealtimeLiveListenerTest {
  private static final Duration WAIT = Duration.ofSeconds(3);
  private MockWebServer server;
  private DashScopeClient client;

  @BeforeEach
  void setUp() throws Exception {
    server = new MockWebServer();
    server.start();
    client =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .timeout(Duration.ofSeconds(10))
            .maxRetries(0)
            .build();
  }

  @AfterEach
  void tearDown() throws Exception {
    client.close();
    server.shutdown();
  }

  @Test
  void lazyCreationHasNoHandshakeAndOldConnectIncludingNullOptionsReturnsReady() throws Exception {
    for (boolean live : new boolean[] {false, true}) {
      for (boolean nullOptions : new boolean[] {false, true}) {
        Peer peer = upgrade();
        try (Session session = create(live, nullOptions ? null : RequestOptions.NONE)) {
          assertNull(
              server.takeRequest(100, TimeUnit.MILLISECONDS), "createSession opened a socket");
          session.connect();
          assertNotNull(server.takeRequest(3, TimeUnit.SECONDS));
          session.send();
          assertEquals("response.create", peer.nextFrame().path("type").asText());
          session.connect();
          assertNull(
              server.takeRequest(100, TimeUnit.MILLISECONDS), "connected session reconnected");
        }
        assertTrue(peer.closed.await(3, TimeUnit.SECONDS), "lazy session did not close its socket");
        peer = upgrade();
        try (Session session = eager(live, nullOptions ? null : RequestOptions.NONE)) {
          assertNotNull(server.takeRequest(3, TimeUnit.SECONDS));
          session.send();
          assertEquals("response.create", peer.nextFrame().path("type").asText());
          assertThrows(SdkException.class, () -> session.listen(new Probe()));
        }
        assertTrue(
            peer.closed.await(3, TimeUnit.SECONDS), "eager session did not close its socket");
      }
    }
  }

  @Test
  void pullAccessorsImmediatelyExcludeRegistrationAndListenerExcludesBothViews() throws Exception {
    for (boolean live : new boolean[] {false, true}) {
      for (boolean typed : new boolean[] {false, true}) {
        try (Session session = create(live, null)) {
          session.pull(typed);
          assertThrows(SdkException.class, () -> session.listen(new Probe()));
        }
        try (Session session = create(live, null)) {
          assertThrows(NullPointerException.class, () -> session.listen(null));
          session.listen(new Probe());
          assertThrows(SdkException.class, () -> session.pull(typed));
          assertThrows(SdkException.class, () -> session.listen(new Probe()));
          assertThrows(SdkException.class, () -> session.listen(new Probe()));
        }
        try (Session session = create(live, null)) {
          assertThrows(SdkException.class, () -> session.await(Duration.ZERO));
        }
      }
    }
  }

  @Test
  void liveTypedViewDefersReaderClaimAndLetsRawReaderClaimFirst() {
    try (Session session = create(true, null)) {
      Iterable<QwenLiveEvent> typed = session.live.typedEvents();
      assertThrows(SdkException.class, () -> session.listen(new Probe()));
      Iterable<JsonNode> raw = session.live.events();
      assertThrows(SdkException.class, session.live::events);
      assertThrows(SdkException.class, typed::iterator);
      session.close();
      assertSame(raw.iterator(), raw.iterator());
      assertFalse(raw.iterator().hasNext());
    }
  }

  @Test
  void liveTypedViewRejectsASecondIteratorEvenForAnEmptyStream() {
    try (Session session = create(true, null)) {
      Iterable<QwenLiveEvent> typed = session.live.typedEvents();
      session.close();
      Iterator<QwenLiveEvent> reader = typed.iterator();
      assertFalse(reader.hasNext());
      assertThrows(NoSuchElementException.class, reader::next);
      assertThrows(SdkException.class, typed::iterator);
    }
  }

  @Test
  void connectedPrecedesHandshakeBurstOnOneSdkThreadWithOriginalPhysicalSnapshot()
      throws Exception {
    for (boolean live : new boolean[] {false, true}) {
      Peer peer = new Peer();
      peer.burst = true;
      server.enqueue(
          new MockResponse().withWebSocketUpgrade(peer).setHeader("x-request-id", "upgrade-id"));
      Probe probe = new Probe();
      CountDownLatch optionEntered = new CountDownLatch(1);
      CountDownLatch optionRelease = new CountDownLatch(1);
      AtomicReference<WsConnectionInfo> original = new AtomicReference<>();
      RequestOptions options =
          RequestOptions.builder()
              .onConnected(
                  info -> {
                    original.set(info);
                    optionEntered.countDown();
                    await(optionRelease);
                  })
              .build();
      try (Session session = create(live, options)) {
        session.listen(probe);
        session.connect();
        try {
          assertTrue(optionEntered.await(3, TimeUnit.SECONDS));
          assertEquals("connected", probe.next());
          assertEquals("session.created", probe.next());
          assertSame(original.get(), probe.info);
          assertEquals(101, probe.info.getStatusCode());
          assertEquals("upgrade-id", probe.info.getRequestId());
          assertEquals(1, probe.threads.size());
          assertFalse(probe.threads.contains(Thread.currentThread()));
          assertNotSame(peer.ioThread, probe.threads.iterator().next());
          assertThrows(SdkException.class, () -> session.listen(new Probe()));
          peer.finish(live);
          assertTrue(session.await(WAIT));
          assertEquals(
              Arrays.asList(live ? "session.closed" : "session.finished", "complete"),
              probe.drain());
          assertNull(probe.failure);
          assertTrue(
              peer.closed.await(3, TimeUnit.SECONDS), "normal listener completion leaked socket");
        } finally {
          optionRelease.countDown();
        }
      }
    }
  }

  @Test
  void immediateServerFinishAndEofDrainAfterSuccessfulUpgrade() throws Exception {
    for (boolean live : new boolean[] {false, true}) {
      Peer peer = upgrade();
      peer.burst = true;
      peer.terminalOnUpgrade = live ? "session.closed" : "session.finished";
      Probe probe = new Probe();
      try (Session session = create(live, null)) {
        session.listen(probe);
        session.connect();
        assertTrue(session.await(WAIT));
        assertEquals(
            Arrays.asList("connected", "session.created", peer.terminalOnUpgrade, "complete"),
            probe.drain());
        assertNull(probe.failure);
        assertTrue(peer.closed.await(3, TimeUnit.SECONDS));
      }
    }
  }

  @Test
  void typedAudioErrorsUnknownFramesAndPerTurnCompletionContinueUntilSessionTerminal()
      throws Exception {
    for (boolean live : new boolean[] {false, true}) {
      Peer peer = upgrade();
      Probe probe = new Probe();
      try (Session session = create(live, null)) {
        session.listen(probe);
        session.connect();
        assertEquals("connected", probe.next());
        peer.send(
            live
                ? "{\"type\":\"session.output_audio.delta\",\"audio\":\"AQID\"}"
                : "{\"type\":\"response.audio.delta\",\"delta\":\"AQID\"}");
        assertEquals(live ? "session.output_audio.delta" : "response.audio.delta", probe.next());
        assertArrayEquals(new byte[] {1, 2, 3}, probe.audio);
        assertEquals(live ? "OUTPUT_AUDIO_DELTA" : "AUDIO_DELTA", probe.kind);
        peer.send(
            "{\"type\":\"error\",\"error\":{\"code\":\"InvalidParameter\",\"message\":\"bad"
                + " turn\"}}");
        assertEquals("error", probe.next());
        assertEquals("ERROR", probe.kind);
        assertEquals("InvalidParameter", probe.raw.path("error").path("code").asText());
        peer.send(
            live
                ? "{\"type\":\"response.event\",\"event\":{\"type\":\"response.completed\"}}"
                : "{\"type\":\"response.done\",\"response\":{\"id\":\"r1\",\"status\":\"completed\"}}");
        assertEquals(live ? "response.event" : "response.done", probe.next());
        assertFalse(session.await(Duration.ZERO), "per-turn completion ended the session");
        peer.send("{\"type\":\"custom.extension\",\"value\":17}");
        assertEquals("custom.extension", probe.next());
        assertEquals("UNKNOWN", probe.kind);
        assertEquals(17, probe.raw.path("value").asInt());
        peer.finish(live);
        assertTrue(session.await(WAIT));
        assertEquals(
            Arrays.asList(live ? "session.closed" : "session.finished", "complete"), probe.drain());
        assertEquals(1, probe.terminals.get());
        assertTrue(session.buffer().isEmpty());
        assertNull(probe.failure);
      }
    }
  }

  @Test
  void terminalDrainsQueuedEventsAndAwaitIncludesTerminalCallback() throws Exception {
    for (boolean live : new boolean[] {false, true}) {
      Peer peer = upgrade();
      Probe probe = new Probe();
      CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
      CountDownLatch terminalEntered = new CountDownLatch(1),
          terminalRelease = new CountDownLatch(1);
      probe.dataAction =
          () -> {
            entered.countDown();
            await(release);
          };
      probe.completeAction =
          () -> {
            terminalEntered.countDown();
            await(terminalRelease);
          };
      try (Session session = create(live, RequestOptions.builder().wsQueueCapacity(4).build())) {
        session.listen(probe);
        session.connect();
        assertEquals("connected", probe.next());
        peer.send("{\"type\":\"session.updated\"}");
        try {
          assertTrue(entered.await(3, TimeUnit.SECONDS));
          peer.send("{\"type\":\"session.updated\"}");
          peer.finish(live);
          assertFalse(session.await(Duration.ZERO));
          release.countDown();
          assertTrue(terminalEntered.await(3, TimeUnit.SECONDS));
          assertFalse(session.await(Duration.ZERO));
        } finally {
          release.countDown();
          terminalRelease.countDown();
        }
        assertTrue(session.await(WAIT));
        assertEquals(
            Arrays.asList(
                "session.updated",
                "session.updated",
                live ? "session.closed" : "session.finished",
                "complete"),
            probe.drain());
        assertTrue(session.buffer().isEmpty());
        assertNull(probe.failure);
      }
    }
  }

  @Test
  void connectedAndEventCallbackExceptionsCloseAndNotifyOriginalErrorOnce() throws Exception {
    for (boolean live : new boolean[] {false, true}) {
      for (boolean connected : new boolean[] {false, true}) {
        Peer peer = upgrade();
        Probe probe = new Probe();
        RuntimeException expected = new IllegalArgumentException("callback failure");
        if (connected)
          probe.connectedAction =
              () -> {
                throw expected;
              };
        else
          probe.dataAction =
              () -> {
                throw expected;
              };
        try (Session session = create(live, null)) {
          session.listen(probe);
          session.connect();
          assertEquals("connected", probe.next());
          if (!connected) peer.send("{\"type\":\"session.updated\"}");
          assertTrue(session.await(WAIT));
          assertSame(expected, probe.failure);
          assertEquals(1, probe.terminals.get());
          assertTrue(peer.closed.await(3, TimeUnit.SECONDS));
          assertTrue(session.buffer().isEmpty());
          assertThrows(RuntimeException.class, session::send);
        }
      }
    }
  }

  @Test
  void
      handshakeAndSynchronousConnectFailuresNotifyAsynchronouslyWithoutConnectedAndFreezeRegistration()
          throws Exception {
    for (boolean live : new boolean[] {false, true}) {
      for (boolean synchronous : new boolean[] {false, true}) {
        if (!synchronous) server.enqueue(new MockResponse().setResponseCode(403));
        Probe probe = new Probe();
        try (Session session =
            create(live, synchronous ? RequestOptions.builder().apiKey("").build() : null)) {
          session.listen(probe);
          RuntimeException expected = assertThrows(RuntimeException.class, session::connect);
          assertTrue(session.await(WAIT));
          assertSame(expected, probe.failure);
          assertEquals(Collections.singletonList("error"), probe.drain());
          assertFalse(probe.threads.contains(Thread.currentThread()));
          assertThrows(SdkException.class, () -> session.listen(new Probe()));
          assertTrue(session.buffer().isEmpty());
        }
      }
    }
  }

  @Test
  void closeDuringHandshakeWakesConnectCancelsCallbacksAndFreezesRegistration() throws Exception {
    for (boolean live : new boolean[] {false, true}) {
      server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE));
      Probe probe = new Probe();
      ExecutorService executor = Executors.newSingleThreadExecutor();
      try (Session session = create(live, null)) {
        session.listen(probe);
        Future<?> connecting = executor.submit(session::connect);
        try {
          assertNotNull(server.takeRequest(3, TimeUnit.SECONDS));
          assertThrows(SdkException.class, () -> session.listen(new Probe()));
          session.close();
          java.util.concurrent.ExecutionException failure =
              assertThrows(
                  java.util.concurrent.ExecutionException.class,
                  () -> connecting.get(3, TimeUnit.SECONDS));
          assertTrue(failure.getCause() instanceof ApiConnectionException);
          assertTrue(session.await(WAIT));
          assertTrue(probe.calls.isEmpty());
          assertEquals(0, probe.terminals.get());
        } finally {
          connecting.cancel(true);
        }
      } finally {
        executor.shutdownNow();
        assertTrue(executor.awaitTermination(3, TimeUnit.SECONDS));
      }
    }
  }

  @Test
  void realtimeAwaitIncludesExplicitHandshakeAbortBeforeAReceiverStarts() throws Exception {
    server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE));
    Probe probe = new Probe();
    CountDownLatch abortEntered = new CountDownLatch(1), releaseAbort = new CountDownLatch(1);
    ExecutorService executor = Executors.newFixedThreadPool(2);
    try (Session session = create(false, null)) {
      session.listen(probe);
      Future<?> connecting = executor.submit(session::connect);
      assertNotNull(server.takeRequest(3, TimeUnit.SECONDS));
      Field socket = RealtimeSession.class.getDeclaredField("socket");
      socket.setAccessible(true);
      synchronized (session.rt) {
        WebSocket original = (WebSocket) socket.get(session.rt);
        assertNotNull(original);
        socket.set(
            session.rt,
            Proxy.newProxyInstance(
                WebSocket.class.getClassLoader(),
                new Class<?>[] {WebSocket.class},
                (proxy, method, args) -> {
                  if ("cancel".equals(method.getName())) {
                    abortEntered.countDown();
                    await(releaseAbort);
                  }
                  try {
                    return method.invoke(original, args);
                  } catch (InvocationTargetException e) {
                    throw e.getCause();
                  }
                }));
      }
      Future<?> closing = executor.submit(session::close);
      try {
        assertTrue(abortEntered.await(3, TimeUnit.SECONDS));
        assertFalse(session.await(Duration.ZERO), "await skipped the pending handshake abort");
        assertFalse(
            session.await(Duration.ofMillis(50)), "await skipped the pending handshake abort");
      } finally {
        releaseAbort.countDown();
      }
      closing.get(3, TimeUnit.SECONDS);
      assertTrue(
          assertThrows(ExecutionException.class, () -> connecting.get(3, TimeUnit.SECONDS))
                  .getCause()
              instanceof ApiConnectionException);
      assertTrue(session.await(WAIT));
      assertTrue(probe.calls.isEmpty());

      Peer next = upgrade();
      session.connect();
      assertEquals("connected", probe.next());
      assertFalse(session.await(Duration.ZERO));
      session.send();
      assertEquals("response.create", next.nextFrame().path("type").asText());
      next.send("{\"type\":\"response.created\"}");
      next.send("{\"type\":\"response.done\"}");
      next.finish(false);
      assertTrue(session.await(WAIT));
      assertEquals(
          Arrays.asList("response.created", "response.done", "session.finished", "complete"),
          probe.drain());
    } finally {
      executor.shutdownNow();
      assertTrue(executor.awaitTermination(3, TimeUnit.SECONDS));
    }
  }

  @Test
  void explicitCloseFromConnectedOrDataCallbackCancelsWithoutSelfWaitOrFalseComplete()
      throws Exception {
    for (boolean live : new boolean[] {false, true}) {
      for (int location = 0; location < 3; location++) {
        Peer peer = upgrade();
        Probe probe = new Probe();
        try (Session session = create(live, null)) {
          Runnable close =
              () -> {
                assertThrows(IllegalStateException.class, () -> session.await(Duration.ZERO));
                session.close();
              };
          if (location == 1) probe.connectedAction = close;
          if (location == 2) probe.dataAction = close;
          session.listen(probe);
          session.connect();
          assertEquals("connected", probe.next());
          if (location == 0) session.close();
          if (location == 2) peer.send("{\"type\":\"session.updated\"}");
          assertTrue(session.await(WAIT));
          assertEquals(0, probe.terminals.get());
          assertTrue(session.buffer().isEmpty());
          assertTrue(peer.closed.await(3, TimeUnit.SECONDS));
          if (live) assertTrue(session.live.awaitClosed(Duration.ZERO));
        }
      }
    }
  }

  @Test
  void realtimeEndSessionFromConnectedAndEventCallbacksDoesNotDeadlock() throws Exception {
    for (boolean connected : new boolean[] {false, true}) {
      Peer peer = upgrade();
      Probe probe = new Probe();
      try (Session session = createLt(null)) {
        Runnable finish =
            () -> {
              assertThrows(IllegalStateException.class, () -> session.await(Duration.ZERO));
              session.rt.endSession(WAIT);
            };
        if (connected) probe.connectedAction = finish;
        else
          probe.dataAction =
              () -> {
                probe.dataAction = () -> {};
                finish.run();
              };
        session.listen(probe);
        session.connect();
        assertEquals("connected", probe.next());
        if (!connected) peer.send("{\"type\":\"session.updated\"}");
        assertTrue(session.await(WAIT));
        assertNull(probe.failure);
        assertEquals(1, probe.terminals.get());
        assertEquals("session.finish", peer.nextFrame().path("type").asText());
        assertTrue(peer.closed.await(3, TimeUnit.SECONDS));
      }
    }
  }

  @Test
  void livetranslateEndSessionCannotSucceedWhenAnEventCallbackFails() throws Exception {
    assertLivetranslateEndSessionCallbackFailure(new IllegalArgumentException("listener failed"));
  }

  @Test
  void livetranslateEndSessionPreservesCheckedCallbackFailure() throws Exception {
    assertLivetranslateEndSessionCallbackFailure(new java.io.IOException("listener failed"));
  }

  private void assertLivetranslateEndSessionCallbackFailure(Throwable cause) throws Exception {
    Peer peer = upgrade();
    peer.finishAck = false;
    Probe probe = new Probe();
    CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
    AtomicReference<Thread> waiter = new AtomicReference<>();
    ExecutorService executor = Executors.newSingleThreadExecutor();
    RealtimeParams params = ltParams();
    try (Session session = new Session(client.audio().realtime().createSession(params), null)) {
      probe.dataAction =
          () -> {
            entered.countDown();
            await(release);
            RealtimeLiveListenerTest.<RuntimeException>sneakyThrow(cause);
          };
      session.listen(probe);
      session.connect();
      assertEquals("connected", probe.next());
      peer.send("{\"type\":\"session.updated\"}");
      Future<?> ending;
      try {
        assertTrue(entered.await(3, TimeUnit.SECONDS));
        session.send();
        assertEquals("response.create", peer.nextFrame().path("type").asText());
        ending =
            executor.submit(
                () -> {
                  waiter.set(Thread.currentThread());
                  session.rt.endSession(Duration.ofSeconds(10));
                });
        assertEquals("session.finish", peer.nextFrame().path("type").asText());
        long deadline = System.nanoTime() + WAIT.toNanos();
        while (waiter.get().getState() != Thread.State.TIMED_WAITING
            && System.nanoTime() < deadline) Thread.yield();
        assertEquals(Thread.State.TIMED_WAITING, waiter.get().getState());
      } finally {
        release.countDown();
      }
      assertTrue(session.await(WAIT));
      assertSame(cause, probe.failure);
      assertEquals(Arrays.asList("session.updated", "error"), probe.drain());
      assertEquals(1, probe.terminals.get());
      Throwable caller =
          assertThrows(ExecutionException.class, () -> ending.get(3, TimeUnit.SECONDS)).getCause();
      if (cause instanceof RuntimeException) assertSame(cause, caller);
      else assertSame(cause, caller.getCause());
    } finally {
      executor.shutdownNow();
      assertTrue(executor.awaitTermination(3, TimeUnit.SECONDS));
    }
  }

  @Test
  void realtimeReservedOverflowWinsOverCheckedCallbackFailure() throws Exception {
    assertReservedOverflowWinsOverCheckedCallbackFailure(false);
  }

  @Test
  void liveReservedOverflowWinsOverCheckedCallbackFailure() throws Exception {
    assertReservedOverflowWinsOverCheckedCallbackFailure(true);
  }

  private void assertReservedOverflowWinsOverCheckedCallbackFailure(boolean live) throws Exception {
    Peer peer = upgrade();
    Probe probe = new Probe();
    CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
    probe.dataAction =
        () -> {
          entered.countDown();
          await(release);
          RealtimeLiveListenerTest.<RuntimeException>sneakyThrow(
              new java.io.IOException("listener failed"));
        };
    try (Session session = create(live, RequestOptions.builder().wsQueueCapacity(1).build())) {
      session.listen(probe);
      session.connect();
      assertEquals("connected", probe.next());
      peer.send("{\"type\":\"session.updated\"}");
      SdkException reserved;
      try {
        assertTrue(entered.await(3, TimeUnit.SECONDS));
        peer.send("{\"type\":\"session.updated\"}");
        peer.send("{\"type\":\"session.updated\"}");
        assertTrue(peer.closed.await(3, TimeUnit.SECONDS));
        reserved = assertThrows(SdkException.class, session::send);
        assertEquals("sdk.ws.QueueCapacityExceeded", reserved.getCode());
      } finally {
        release.countDown();
      }
      assertTrue(session.await(WAIT));
      assertSame(reserved, probe.failure);
      assertEquals(1, probe.terminals.get());
    }
  }

  @SuppressWarnings("unchecked")
  private static <E extends Throwable> void sneakyThrow(Throwable cause) throws E {
    throw (E) cause;
  }

  @Test
  void callerEndSessionTimeoutReachesErrorAndWakesBlockedReceiver() throws Exception {
    Peer peer = upgrade();
    peer.finishAck = false;
    Probe probe = new Probe();
    try (Session session = createLt(null)) {
      session.listen(probe);
      session.connect();
      assertEquals("connected", probe.next());
      RuntimeException expected =
          assertThrows(
              ApiTimeoutException.class, () -> session.rt.endSession(Duration.ofMillis(100)));
      assertTrue(session.await(WAIT));
      assertSame(expected, probe.failure);
      assertEquals(Collections.singletonList("error"), probe.drain());
      assertTrue(peer.closed.await(3, TimeUnit.SECONDS));
    }
  }

  @Test
  void reservedSendFailureWinsOverConcurrentReceiverInterruption() throws Exception {
    assertReservedSendFailureWinsOverReceiverInterruption(false);
  }

  @Test
  void reservedSendFailureSurvivesCloseAndConcurrentReceiverInterruption() throws Exception {
    assertReservedSendFailureWinsOverReceiverInterruption(true);
  }

  private void assertReservedSendFailureWinsOverReceiverInterruption(boolean close)
      throws Exception {
    Peer peer = upgrade();
    Probe probe = new Probe();
    AtomicReference<Thread> receiver = new AtomicReference<>();
    CountDownLatch connected = new CountDownLatch(1);
    probe.connectedAction =
        () -> {
          receiver.set(Thread.currentThread());
          connected.countDown();
        };
    try (Session session =
        createLt(RequestOptions.builder().timeout(Duration.ofSeconds(5)).build())) {
      session.listen(probe);
      session.connect();
      assertEquals("connected", probe.next());
      await(connected);
      awaitTimedWaiting(receiver.get());
      SdkException reserved;
      synchronized (session.rt) {
        synchronized (field(session.rt, "pumpLock")) {
          rejectSends(session.rt);
          receiver.get().interrupt();
          reserved = assertThrows(SdkException.class, session::send);
          if (close) {
            session.close();
          }
        }
      }
      assertEquals("sdk.ws.UpstreamQueueFull", reserved.getCode());
      assertTrue(session.await(WAIT));
      assertSame(reserved, probe.failure);
      assertSame(reserved, assertThrows(SdkException.class, session.rt::endSession));
      assertEquals(Collections.singletonList("error"), probe.drain());
      assertEquals(1, probe.terminals.get());
      assertTrue(peer.closed.await(3, TimeUnit.SECONDS));
    }
  }

  @Test
  void livetranslateEndSessionCannotSucceedAfterReceiverTimeout() throws Exception {
    assertLivetranslateEndSessionReceiverFailure(false);
  }

  @Test
  void livetranslateEndSessionCannotSucceedAfterReceiverInterruption() throws Exception {
    assertLivetranslateEndSessionReceiverFailure(true);
  }

  private void assertLivetranslateEndSessionReceiverFailure(boolean interrupt) throws Exception {
    Peer peer = upgrade();
    peer.finishAck = false;
    Probe probe = new Probe();
    CountDownLatch connectedEntered = new CountDownLatch(1);
    CountDownLatch releaseConnected = new CountDownLatch(1);
    CountDownLatch connectedReturned = new CountDownLatch(1);
    AtomicReference<Thread> receiver = new AtomicReference<>();
    AtomicReference<Thread> waiter = new AtomicReference<>();
    ExecutorService executor = Executors.newSingleThreadExecutor();
    RealtimeParams params = ltParams();
    RequestOptions options =
        RequestOptions.builder().timeout(Duration.ofSeconds(interrupt ? 5 : 1)).build();
    probe.connectedAction =
        () -> {
          receiver.set(Thread.currentThread());
          connectedEntered.countDown();
          await(releaseConnected);
          connectedReturned.countDown();
        };
    try (Session session =
        new Session(client.audio().realtime().createSession(params, options), null)) {
      session.listen(probe);
      session.connect();
      assertEquals("connected", probe.next());
      assertTrue(connectedEntered.await(3, TimeUnit.SECONDS));
      session.send();
      assertEquals("response.create", peer.nextFrame().path("type").asText());
      Future<?> ending =
          executor.submit(
              () -> {
                waiter.set(Thread.currentThread());
                session.rt.endSession(Duration.ofSeconds(10));
              });
      try {
        assertEquals("session.finish", peer.nextFrame().path("type").asText());
        awaitTimedWaiting(waiter.get());
        assertFalse(ending.isDone(), "unanswered response.create must keep endSession waiting");
        // Start the receiver's shorter deadline only after the caller is waiting for its response.
        releaseConnected.countDown();
        if (interrupt) {
          assertTrue(connectedReturned.await(3, TimeUnit.SECONDS));
          // The callback's latch wait has exited; this timed wait is now the idle receive loop.
          awaitTimedWaiting(receiver.get());
          receiver.get().interrupt();
        }
        assertTrue(session.await(WAIT));
        assertTrue(probe.failure instanceof ApiConnectionException);
        ApiConnectionException failure = (ApiConnectionException) probe.failure;
        if (interrupt) {
          assertEquals("sdk.ConnectionInterrupted", failure.getCode());
          assertTrue(failure.getCause() instanceof InterruptedException);
        } else {
          assertTrue(failure instanceof ApiTimeoutException);
          assertEquals("sdk.Timeout", failure.getCode());
        }
        assertTrue(failure.getMessage().contains("waiting for realtime event"));
        assertEquals(Collections.singletonList("error"), probe.drain());
        assertEquals(1, probe.terminals.get());
        assertTrue(session.buffer().isEmpty());
        assertTrue(peer.closed.await(3, TimeUnit.SECONDS), "receiver failure leaked its socket");
        // Cleanup cannot turn an unacknowledged finish into successful livetranslate completion.
        Throwable caller =
            assertThrows(ExecutionException.class, () -> ending.get(3, TimeUnit.SECONDS))
                .getCause();
        assertSame(failure, caller);
      } finally {
        releaseConnected.countDown();
        ending.cancel(true);
      }
    } finally {
      releaseConnected.countDown();
      executor.shutdownNow();
      assertTrue(executor.awaitTermination(3, TimeUnit.SECONDS));
    }
  }

  @Test
  void senderFailureNotifiesBeforeCancellationOutsideSessionLocks() throws Exception {
    for (boolean live : new boolean[] {false, true}) {
      Peer peer = upgrade();
      Probe probe = new Probe();
      try (Session session = create(live, null)) {
        session.listen(probe);
        session.connect();
        assertEquals("connected", probe.next());
        rejectSends(session.real());
        RuntimeException expected = assertThrows(SdkException.class, session::send);
        assertTrue(session.await(WAIT));
        assertSame(expected, probe.failure);
        assertEquals(Collections.singletonList("error"), probe.drain());
        assertTrue(peer.closed.await(3, TimeUnit.SECONDS));
      }
    }
  }

  @Test
  void realtimePreconnectSendDoesNotPoisonConcurrentConnect() throws Exception {
    preconnectSendDoesNotPoisonConcurrentConnect(false);
  }

  @Test
  void livePreconnectSendDoesNotPoisonConcurrentConnect() throws Exception {
    preconnectSendDoesNotPoisonConcurrentConnect(true);
  }

  private void preconnectSendDoesNotPoisonConcurrentConnect(boolean live) throws Exception {
    Peer peer = upgrade();
    Probe probe = new Probe();
    CountDownLatch connectorReady = new CountDownLatch(1), allowConnect = new CountDownLatch(1);
    CountDownLatch releaseError = new CountDownLatch(1);
    // If misuse incorrectly starts an error worker, keep it active as the other caller connects.
    probe.errorAction = () -> await(releaseError);
    ExecutorService executor = Executors.newSingleThreadExecutor();
    try (Session session = create(live, null)) {
      session.listen(probe);
      Future<?> connecting =
          executor.submit(
              () -> {
                connectorReady.countDown();
                await(allowConnect);
                session.connect();
              });
      try {
        assertTrue(connectorReady.await(3, TimeUnit.SECONDS));
        assertEquals(
            "sdk.ws.IllegalState", assertThrows(SdkException.class, session::send).getCode());
        assertEquals(0, server.getRequestCount());
        allowConnect.countDown();
        connecting.get(3, TimeUnit.SECONDS);
        assertEquals("connected", probe.next());
        session.send();
        assertEquals("response.create", peer.nextFrame().path("type").asText());
        if (!live) {
          peer.send("{\"type\":\"response.created\"}");
          peer.send("{\"type\":\"response.done\"}");
        }
        peer.finish(live);
        assertTrue(session.await(WAIT));
        assertEquals(
            live
                ? Arrays.asList("session.closed", "complete")
                : Arrays.asList(
                    "response.created", "response.done", "session.finished", "complete"),
            probe.drain());
        assertNull(probe.failure);
        assertEquals(1, server.getRequestCount());
      } finally {
        releaseError.countDown();
        connecting.cancel(true);
      }
    } finally {
      executor.shutdownNow();
      assertTrue(executor.awaitTermination(3, TimeUnit.SECONDS));
    }
  }

  @Test
  void realtimeLateSendFromResultCallbackDoesNotReplaceAcceptedTerminal() throws Exception {
    lateSendFromResultCallbackDoesNotReplaceAcceptedTerminal(false);
  }

  @Test
  void liveLateSendFromResultCallbackDoesNotReplaceAcceptedTerminal() throws Exception {
    lateSendFromResultCallbackDoesNotReplaceAcceptedTerminal(true);
  }

  private void lateSendFromResultCallbackDoesNotReplaceAcceptedTerminal(boolean live)
      throws Exception {
    Peer peer = upgrade();
    Probe probe = new Probe();
    CountDownLatch entered = new CountDownLatch(1), terminalAccepted = new CountDownLatch(1);
    try (Session session = live ? create(true, null) : createLt(null)) {
      probe.dataAction =
          () -> {
            entered.countDown();
            await(terminalAccepted);
            assertEquals(
                "sdk.ws.IllegalState", assertThrows(SdkException.class, session::send).getCode());
            if (!live) {
              assertEquals(
                  "sdk.ws.IllegalState",
                  assertThrows(SdkException.class, () -> session.rt.endSession(WAIT)).getCode());
            }
            probe.dataAction = () -> {};
          };
      session.listen(probe);
      session.connect();
      assertEquals("connected", probe.next());
      String result = live ? "response.event" : "response.done";
      peer.send("{\"type\":\"" + result + "\"}");
      try {
        assertTrue(entered.await(3, TimeUnit.SECONDS));
        if (live) {
          peer.finish(true);
          assertTrue(session.live.awaitClosed(WAIT));
        } else {
          session.rt.endSession(WAIT); // Peer sends session.finished in response.
        }
      } finally {
        terminalAccepted.countDown();
      }
      assertTrue(session.await(WAIT));
      assertEquals(
          Arrays.asList(result, live ? "session.closed" : "session.finished", "complete"),
          probe.drain());
      assertNull(probe.failure);
      assertTrue(peer.closed.await(3, TimeUnit.SECONDS));
    }
  }

  @Test
  void slowCallbackOverflowsOriginalBoundedQueueAndFailsAfterCallbackReturns() throws Exception {
    for (boolean live : new boolean[] {false, true}) {
      Peer peer = upgrade();
      Probe probe = new Probe();
      CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
      probe.dataAction =
          () -> {
            entered.countDown();
            await(release);
          };
      try (Session session = create(live, RequestOptions.builder().wsQueueCapacity(2).build())) {
        session.listen(probe);
        session.connect();
        assertEquals("connected", probe.next());
        peer.send("{\"type\":\"session.updated\"}");
        try {
          assertTrue(entered.await(3, TimeUnit.SECONDS));
          for (int i = 0; i < 12; i++) peer.send("{\"type\":\"session.updated\"}");
          assertTrue(peer.closed.await(3, TimeUnit.SECONDS), "overflow did not close real socket");
          assertFalse(session.await(Duration.ZERO));
          assertEquals(0, probe.terminals.get(), "error raced active callback");
          assertTrue(session.buffer().size() <= 2);
        } finally {
          release.countDown();
        }
        assertTrue(session.await(WAIT));
        assertEquals("sdk.ws.QueueCapacityExceeded", ((SdkException) probe.failure).getCode());
        assertEquals(Arrays.asList("session.updated", "error"), probe.drain());
        assertEquals(1, probe.terminals.get());
        assertTrue(session.buffer().isEmpty());
      }
    }
  }

  @Test
  void reservedOverflowWinsOverAnExceptionFromTheActiveCallback() throws Exception {
    for (boolean live : new boolean[] {false, true}) {
      for (boolean connected : new boolean[] {false, true}) {
        Peer peer = upgrade();
        Probe probe = new Probe();
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        Runnable throwAfterOverflow =
            () -> {
              entered.countDown();
              await(release);
              throw new IllegalArgumentException("later callback failure");
            };
        if (connected) probe.connectedAction = throwAfterOverflow;
        else probe.dataAction = throwAfterOverflow;
        try (Session session = create(live, RequestOptions.builder().wsQueueCapacity(1).build())) {
          session.listen(probe);
          session.connect();
          try {
            assertEquals("connected", probe.next());
            session.send();
            assertEquals("response.create", peer.nextFrame().path("type").asText());
            if (!connected) peer.send("{\"type\":\"session.updated\"}");
            assertTrue(entered.await(3, TimeUnit.SECONDS));
            peer.send("{\"type\":\"session.updated\"}");
            peer.send("{\"type\":\"session.updated\"}");
            assertTrue(peer.closed.await(3, TimeUnit.SECONDS), "overflow did not abort the socket");
            SdkException reserved = assertThrows(SdkException.class, session::send);
            assertEquals("sdk.ws.QueueCapacityExceeded", reserved.getCode());
            assertEquals(0, probe.terminals.get());
            release.countDown();
            assertTrue(session.await(WAIT));
            assertSame(reserved, probe.failure);
            assertEquals(1, probe.terminals.get());
          } finally {
            release.countDown();
          }
        }
      }
    }
  }

  @Test
  void realtimeReconnectRejectsUntilOldWorkerAndTerminalCallbackFinishThenGetsFreshPhysicalId()
      throws Exception {
    Peer first = upgrade();
    Probe probe = new Probe();
    CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
    probe.completeAction =
        () -> {
          entered.countDown();
          await(release);
        };
    try (Session session = create(false, null)) {
      session.listen(probe);
      session.connect();
      assertEquals("connected", probe.next());
      String oldId = probe.info.getConnectionId();
      first.finish(false);
      try {
        assertTrue(entered.await(3, TimeUnit.SECONDS));
        assertThrows(SdkException.class, session::connect);
        session.close();
        assertThrows(SdkException.class, session::connect);
      } finally {
        release.countDown();
      }
      assertTrue(session.await(WAIT));
      assertEquals(Arrays.asList("session.finished", "complete"), probe.drain());
      probe.completeAction = () -> {};
      Peer second = upgrade();
      session.connect();
      assertEquals("connected", probe.next());
      assertNotEquals(oldId, probe.info.getConnectionId());
      second.send("{\"type\":\"session.created\",\"session\":{\"id\":\"fresh\"}}");
      assertEquals("session.created", probe.next());
      session.send();
      assertEquals("response.create", second.nextFrame().path("type").asText());
      assertFalse(second.closed.await(100, TimeUnit.MILLISECONDS), "old worker closed new socket");
      second.finish(false);
      assertTrue(session.await(WAIT));
      assertEquals(2, probe.terminals.get());
      assertNull(probe.failure);
      assertEquals(2, server.getRequestCount());
    }
  }

  @Test
  void realtimeCloseWhileCallbackBlockedRejectsReconnectUntilCancellationActuallyFinishes()
      throws Exception {
    upgrade();
    Probe probe = new Probe();
    CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
    probe.connectedAction =
        () -> {
          entered.countDown();
          await(release);
          throw new IllegalArgumentException("old worker");
        };
    try (Session session = create(false, null)) {
      session.listen(probe);
      session.connect();
      try {
        assertTrue(entered.await(3, TimeUnit.SECONDS));
        session.close();
        assertThrows(SdkException.class, session::connect);
        assertFalse(session.await(Duration.ZERO));
      } finally {
        release.countDown();
      }
      assertTrue(session.await(WAIT));
      assertEquals(0, probe.terminals.get());
      probe.connectedAction = () -> {};
      Peer second = upgrade();
      session.connect();
      assertEquals("connected", probe.next()); // first generation notification
      assertEquals("connected", probe.next());
      second.finish(false);
      assertTrue(session.await(WAIT));
      assertNull(probe.failure);
    }
  }

  @Test
  void liveCloseKeepsGracefulAckWindowAndRemainsTerminalWithoutReconnect() throws Exception {
    Peer peer = upgrade();
    peer.closeAck = false;
    Probe probe = new Probe();
    ExecutorService executor = Executors.newSingleThreadExecutor();
    try (Session session = create(true, null)) {
      session.listen(probe);
      session.connect();
      assertEquals("connected", probe.next());
      Future<?> closing = executor.submit(session::close);
      try {
        assertEquals("session.close", peer.nextFrame().path("type").asText());
        assertFalse(
            peer.closing.await(100, TimeUnit.MILLISECONDS), "WS close preceded delayed ACK");
        assertFalse(session.live.awaitClosed(Duration.ZERO));
        Thread worker = probe.threads.iterator().next();
        worker.join(1_000);
        assertFalse(worker.isAlive(), "canceled receiver did not exit");
        session.close(); // A second close must not complete the first one's cleanup.
        assertFalse(session.await(Duration.ofMillis(100)), "listener await skipped close cleanup");
        assertFalse(closing.isDone(), "first close returned before the ACK");
        peer.send("{\"type\":\"session.closed\",\"reason\":\"delayed_ack\"}");
        closing.get(3, TimeUnit.SECONDS);
        assertTrue(session.live.awaitClosed(WAIT));
        assertEquals("delayed_ack", session.live.getCloseReason());
        assertTrue(session.await(WAIT));
        assertEquals(0, probe.terminals.get());
        assertThrows(SdkException.class, session::connect);
        assertEquals(1, server.getRequestCount());
      } finally {
        closing.cancel(true);
      }
    } finally {
      executor.shutdownNow();
      assertTrue(executor.awaitTermination(3, TimeUnit.SECONDS));
    }
  }

  @Test
  void closeBeforeFirstConnectCancelsListenerAndRealtimeCanUseItInFreshGeneration()
      throws Exception {
    for (boolean live : new boolean[] {false, true}) {
      Probe probe = new Probe();
      try (Session session = create(live, null)) {
        session.listen(probe);
        assertFalse(session.await(Duration.ZERO));
        assertThrows(IllegalArgumentException.class, () -> session.await(Duration.ofMillis(-1)));
        session.close();
        assertTrue(session.await(WAIT));
        assertTrue(probe.calls.isEmpty());
        assertThrows(SdkException.class, () -> session.listen(probe));
        if (live) {
          assertThrows(SdkException.class, session::connect);
        } else {
          Peer peer = upgrade();
          session.connect();
          assertEquals("connected", probe.next());
          peer.finish(false);
          assertTrue(session.await(WAIT));
          assertEquals(Arrays.asList("session.finished", "complete"), probe.drain());
        }
      }
    }
  }

  @Test
  void livePullDrainsFullQueueThenCloseAcknowledgement() throws Exception {
    Peer peer = upgrade();
    try (Session session = create(true, RequestOptions.builder().wsQueueCapacity(2).build())) {
      session.connect();
      session.send();
      assertEquals("response.create", peer.nextFrame().path("type").asText());
      peer.send("{\"type\":\"session.updated\"}");
      peer.send("{\"type\":\"response.event\"}");
      peer.finish(true);
      assertTrue(session.live.awaitClosed(WAIT));
      assertEquals("done", session.live.getCloseReason());
      List<String> types = new ArrayList<>();
      assertDoesNotThrow(
          () -> {
            for (JsonNode event : session.live.events()) types.add(event.path("type").asText());
          });
      assertEquals(Arrays.asList("session.updated", "response.event", "session.closed"), types);
    }
  }

  @Test
  void liveTerminalConfirmationCannotBypassBoundedQueueWhileConnectedCallbackIsSlow()
      throws Exception {
    Peer peer = upgrade();
    Probe probe = new Probe();
    CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
    probe.connectedAction =
        () -> {
          entered.countDown();
          await(release);
        };
    try (Session session = create(true, RequestOptions.builder().wsQueueCapacity(2).build())) {
      session.listen(probe);
      session.connect();
      try {
        assertTrue(entered.await(3, TimeUnit.SECONDS));
        peer.send("{\"type\":\"session.updated\"}");
        peer.send("{\"type\":\"session.updated\"}");
        peer.finish(true);
        assertTrue(session.live.awaitClosed(WAIT), "terminal receipt metadata was lost");
        assertTrue(
            peer.closed.await(3, TimeUnit.SECONDS), "terminal frame bypassed queue capacity");
        assertTrue(session.buffer().size() <= 2);
        assertFalse(session.await(Duration.ZERO));
      } finally {
        release.countDown();
      }
      assertTrue(session.await(WAIT));
      assertEquals("sdk.ws.QueueCapacityExceeded", ((SdkException) probe.failure).getCode());
      assertEquals(Arrays.asList("connected", "error"), probe.drain());
      assertEquals(1, probe.terminals.get());
      assertTrue(session.buffer().isEmpty());
    }
  }

  @Test
  void terminalCallbackExceptionsNeverRecurAndEarlyEofIsNotCompletion() throws Exception {
    for (boolean live : new boolean[] {false, true}) {
      for (boolean error : new boolean[] {false, true}) {
        Peer peer = upgrade();
        Probe probe = new Probe();
        probe.completeAction =
            () -> {
              throw new IllegalArgumentException("terminal");
            };
        probe.errorAction =
            () -> {
              throw new IllegalArgumentException("terminal");
            };
        try (Session session = create(live, null)) {
          session.listen(probe);
          session.connect();
          assertEquals("connected", probe.next());
          if (error) peer.close(1000, "early EOF");
          else peer.finish(live);
          assertTrue(session.await(WAIT));
          assertEquals(1, probe.terminals.get());
          if (error) assertTrue(probe.failure instanceof ApiConnectionException);
          else assertNull(probe.failure);
          assertTrue(peer.closed.await(3, TimeUnit.SECONDS));
          if (live) assertThrows(SdkException.class, session::connect);
        }
      }
    }
  }

  @Test
  void forceCloseAbortsTransportWithoutProtocolCloseOrBusinessCompletion() throws Exception {
    for (boolean live : new boolean[] {false, true}) {
      Peer peer = upgrade();
      Probe probe = new Probe();
      try (Session session = create(live, null)) {
        session.listen(probe);
        session.connect();
        assertEquals("connected", probe.next());
        if (live) session.live.forceClose();
        else session.rt.forceClose();
        assertTrue(session.await(WAIT));
        assertTrue(peer.closed.await(3, TimeUnit.SECONDS));
        assertEquals(1L, peer.closing.getCount(), "forceClose sent a WebSocket Close frame");
        assertTrue(peer.frames.isEmpty(), "forceClose sent a session.close event");
        assertEquals(0, probe.terminals.get());
        assertNull(probe.failure);
        assertThrows(SdkException.class, session::send);
        if (live) {
          session.live.forceClose();
          assertFalse(session.live.awaitClosed(Duration.ZERO));
          assertThrows(SdkException.class, session::connect);
        } else {
          session.rt.forceClose();
          Peer replacement = upgrade();
          session.connect();
          assertEquals("connected", probe.next());
          session.send();
          assertEquals("response.create", replacement.nextFrame().path("type").asText());
        }
      }
    }
  }

  @Test
  void clientReportsPhysicalCloseOnceForNormalForcedAndPeerTermination() throws Exception {
    BlockingQueue<WsCloseInfo> closes = new ArrayBlockingQueue<>(10);
    client.close();
    client =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .timeout(Duration.ofSeconds(10))
            .maxRetries(0)
            .onClose(closes::add)
            .build();
    for (boolean live : new boolean[] {false, true}) {
      for (int mode = 0; mode < 3; mode++) {
        Peer peer = upgrade();
        Probe probe = new Probe();
        try (Session session = create(live, null)) {
          session.listen(probe);
          session.connect();
          assertEquals("connected", probe.next());
          assertTrue(closes.isEmpty());
          if (mode == 0) session.close();
          else if (mode == 1) {
            if (live) session.live.forceClose();
            else session.rt.forceClose();
          } else peer.close(1011, "server failure");
          assertTrue(peer.closed.await(3, TimeUnit.SECONDS));
          WsCloseInfo close = closes.poll(3, TimeUnit.SECONDS);
          assertNotNull(close, "physical termination was not reported");
          assertEquals(probe.info.getConnectionId(), close.getConnectionInfo().getConnectionId());
          if (mode == 1) {
            assertFalse(close.isClean());
            assertNull(close.getCode());
            assertNull(close.getReason());
            assertInstanceOf(ApiConnectionException.class, close.getFailure());
          } else {
            assertTrue(close.isClean());
            assertEquals(Integer.valueOf(mode == 0 ? 1000 : 1011), close.getCode());
            assertEquals(mode == 0 ? "bye" : "server failure", close.getReason());
            assertNull(close.getFailure());
          }
          session.close();
          assertNull(closes.poll(100, TimeUnit.MILLISECONDS), "duplicate physical close callback");
        }
      }
    }
  }

  @Test
  void realtimeReconnectDoesNotSuppressPreviousPhysicalCloseCallback() throws Exception {
    BlockingQueue<WsCloseInfo> closes = new ArrayBlockingQueue<>(10);
    client.close();
    client =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .timeout(Duration.ofSeconds(10))
            .maxRetries(0)
            .onClose(closes::add)
            .build();
    CountDownLatch releaseClose = new CountDownLatch(1);
    Peer old = upgrade();
    old.closingAction = () -> await(releaseClose);
    Probe probe = new Probe();
    try (Session session = create(false, null)) {
      session.listen(probe);
      session.connect();
      assertEquals("connected", probe.next());
      String oldId = probe.info.getConnectionId();
      session.close();
      assertTrue(session.await(WAIT));
      assertTrue(old.closing.await(3, TimeUnit.SECONDS));
      assertTrue(closes.isEmpty(), "onClosing was treated as physical termination");
      Peer replacement = upgrade();
      session.connect();
      assertEquals("connected", probe.next());
      String newId = probe.info.getConnectionId();
      assertNotEquals(oldId, newId);
      releaseClose.countDown();
      WsCloseInfo previous = closes.poll(3, TimeUnit.SECONDS);
      assertNotNull(previous);
      assertEquals(oldId, previous.getConnectionInfo().getConnectionId());
      session.send();
      assertEquals("response.create", replacement.nextFrame().path("type").asText());
      session.close();
      WsCloseInfo current = closes.poll(3, TimeUnit.SECONDS);
      assertNotNull(current);
      assertEquals(newId, current.getConnectionInfo().getConnectionId());
      assertNull(closes.poll(100, TimeUnit.MILLISECONDS));
    } finally {
      releaseClose.countDown();
    }
  }

  @Test
  void rootClientOwnsIndependentSocketsEvenWithInjectedHttpClient() throws Exception {
    okhttp3.OkHttpClient injected = new okhttp3.OkHttpClient();
    try {
      for (boolean live : new boolean[] {false, true}) {
        BlockingQueue<WsCloseInfo> closes = new ArrayBlockingQueue<>(10);
        client.close();
        client =
            DashScopeClient.builder()
                .apiKey("test-key")
                .baseUrl(server.url("/").toString())
                .timeout(Duration.ofSeconds(10))
                .maxRetries(0)
                .httpClient(injected)
                .onClose(closes::add)
                .build();
        DashScopeClient derived =
            client.withOptions(ClientOptions.builder().timeout(Duration.ofSeconds(30)).build());
        Peer peer = upgrade();
        Probe probe = new Probe();
        try (Session session =
            live
                ? new Session(null, derived.audio().live().createSession(liveParams()))
                : new Session(derived.audio().realtime().createSession(rtParams()), null)) {
          session.listen(probe);
          session.connect();
          assertEquals("connected", probe.next());
          derived.close();
          assertNull(closes.poll(100, TimeUnit.MILLISECONDS));
          assertEquals(1L, peer.closed.getCount());
          client.close();
          assertTrue(
              peer.closed.await(3, TimeUnit.SECONDS), "root close leaked the independent socket");
          WsCloseInfo close = closes.poll(3, TimeUnit.SECONDS);
          assertNotNull(close);
          assertEquals(probe.info.getConnectionId(), close.getConnectionInfo().getConnectionId());
          assertTrue(close.isClean());
          assertFalse(injected.dispatcher().executorService().isShutdown());
        }
      }
    } finally {
      injected.dispatcher().executorService().shutdown();
      injected.connectionPool().evictAll();
    }
  }

  @Test
  void failedRealtimeAndLiveHandshakeDoNotInventPhysicalClose() throws Exception {
    BlockingQueue<WsCloseInfo> closes = new ArrayBlockingQueue<>(10);
    client.close();
    client =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .timeout(Duration.ofSeconds(10))
            .maxRetries(0)
            .onClose(closes::add)
            .build();
    for (boolean live : new boolean[] {false, true}) {
      server.enqueue(new MockResponse().setResponseCode(403));
      try (Session session = create(live, null)) {
        assertThrows(
            com.alibaba.dashscope.errors.PermissionDeniedException.class, session::connect);
      }
    }
    assertNull(closes.poll(100, TimeUnit.MILLISECONDS));
  }

  @Test
  void liveForceCloseAbortsAnInProgressGracefulCloseWithoutCompletingActiveCallback()
      throws Exception {
    assertLivePendingCloseAborted(false);
  }

  @Test
  void rootCloseAbortsAnAlreadyDetachedLiveSocketDuringGracefulClose() throws Exception {
    assertLivePendingCloseAborted(true);
  }

  private void assertLivePendingCloseAborted(boolean rootClose) throws Exception {
    BlockingQueue<WsCloseInfo> closes = new ArrayBlockingQueue<>(10);
    client.close();
    client =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .timeout(Duration.ofSeconds(10))
            .maxRetries(0)
            .onClose(closes::add)
            .build();
    Peer peer = upgrade();
    peer.closeAck = false;
    Probe probe = new Probe();
    CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
    probe.dataAction =
        () -> {
          entered.countDown();
          await(release);
        };
    ExecutorService executor = Executors.newSingleThreadExecutor();
    try (Session session = create(true, null)) {
      session.listen(probe);
      session.connect();
      assertEquals("connected", probe.next());
      peer.send("{\"type\":\"session.updated\"}");
      try {
        assertTrue(entered.await(3, TimeUnit.SECONDS));
        Future<?> closing = executor.submit(session::close);
        assertEquals("session.close", peer.nextFrame().path("type").asText());
        assertFalse(closing.isDone());
        if (rootClose) client.close();
        else session.live.forceClose();
        assertDoesNotThrow(
            () -> closing.get(500, TimeUnit.MILLISECONDS),
            "forceClose did not wake the graceful close worker");
        WsCloseInfo close = closes.poll(500, TimeUnit.MILLISECONDS);
        assertNotNull(close, "forceClose did not physically abort the detached socket");
        assertEquals(probe.info.getConnectionId(), close.getConnectionInfo().getConnectionId());
        assertFalse(close.isClean());
        assertInstanceOf(ApiConnectionException.class, close.getFailure());
        assertTrue(peer.closed.await(500, TimeUnit.MILLISECONDS));
        assertEquals(1L, peer.closing.getCount(), "graceful caller sent WS Close after forceClose");
        assertTrue(peer.frames.isEmpty());
        assertFalse(session.await(Duration.ZERO), "forceClose completed an active callback");
        assertEquals(0, probe.terminals.get());
      } finally {
        release.countDown();
      }
      assertTrue(session.await(WAIT));
      assertEquals(0, probe.terminals.get());
      assertNull(probe.failure);
      assertNull(closes.poll(100, TimeUnit.MILLISECONDS));
    } finally {
      executor.shutdownNow();
      assertTrue(executor.awaitTermination(3, TimeUnit.SECONDS));
    }
  }

  @Test
  void realtimeForceCloseAbortsDelayedHandshakeWithoutCompletingActiveCallback() throws Exception {
    BlockingQueue<WsCloseInfo> closes = new ArrayBlockingQueue<>(10);
    client.close();
    client =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .timeout(Duration.ofSeconds(10))
            .maxRetries(0)
            .onClose(closes::add)
            .build();
    CountDownLatch releaseClose = new CountDownLatch(1);
    CountDownLatch enteredCallback = new CountDownLatch(1);
    CountDownLatch releaseCallback = new CountDownLatch(1);
    Peer peer = upgrade();
    peer.closingAction = () -> await(releaseClose);
    Probe probe = new Probe();
    probe.dataAction =
        () -> {
          enteredCallback.countDown();
          await(releaseCallback);
        };
    try (Session session = create(false, null)) {
      session.listen(probe);
      session.connect();
      assertEquals("connected", probe.next());
      String previousId = probe.info.getConnectionId();
      peer.send("{\"type\":\"session.created\",\"session\":{\"id\":\"blocked\"}}");
      assertTrue(enteredCallback.await(3, TimeUnit.SECONDS));
      session.close();
      assertTrue(peer.closing.await(3, TimeUnit.SECONDS));
      session.rt.forceClose();
      WsCloseInfo close = closes.poll(500, TimeUnit.MILLISECONDS);
      assertNotNull(close, "forceClose did not abort the detached physical socket");
      assertEquals(previousId, close.getConnectionInfo().getConnectionId());
      assertFalse(close.isClean());
      assertInstanceOf(ApiConnectionException.class, close.getFailure());
      assertFalse(session.await(Duration.ZERO), "forceClose completed an active callback");
      assertEquals(0, probe.terminals.get());
      assertNull(probe.failure);
      releaseCallback.countDown();
      assertTrue(session.await(WAIT));
      assertEquals(Collections.singletonList("session.created"), probe.drain());
      Peer replacement = upgrade();
      session.connect();
      assertEquals("connected", probe.next());
      String currentId = probe.info.getConnectionId();
      assertNotEquals(previousId, currentId);
      releaseClose.countDown();
      assertTrue(peer.closed.await(3, TimeUnit.SECONDS));
      session.send();
      assertEquals("response.create", replacement.nextFrame().path("type").asText());
      session.rt.forceClose();
      WsCloseInfo current = closes.poll(500, TimeUnit.MILLISECONDS);
      assertNotNull(current);
      assertEquals(currentId, current.getConnectionInfo().getConnectionId());
      assertTrue(session.await(WAIT));
      assertEquals(0, probe.terminals.get());
      assertNull(
          closes.poll(100, TimeUnit.MILLISECONDS), "physical termination was reported twice");
    } finally {
      releaseCallback.countDown();
      releaseClose.countDown();
    }
  }

  @Test
  void rootCloseAbortsDetachedRealtimeGenerationAndGracefullyClosesReplacement() throws Exception {
    BlockingQueue<WsCloseInfo> closes = new ArrayBlockingQueue<>(10);
    client.close();
    client =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .timeout(Duration.ofSeconds(10))
            .maxRetries(0)
            .onClose(closes::add)
            .build();
    CountDownLatch releaseClose = new CountDownLatch(1);
    Peer old = upgrade();
    old.closingAction = () -> await(releaseClose);
    Probe probe = new Probe();
    try (Session session = create(false, null)) {
      session.listen(probe);
      session.connect();
      assertEquals("connected", probe.next());
      String oldId = probe.info.getConnectionId();
      session.close();
      assertTrue(session.await(WAIT));
      assertTrue(old.closing.await(3, TimeUnit.SECONDS));
      Peer replacement = upgrade();
      session.connect();
      assertEquals("connected", probe.next());
      String newId = probe.info.getConnectionId();
      assertNotEquals(oldId, newId);
      client.close(); // The old peer cannot ACK until after both physical outcomes are checked.
      WsCloseInfo first = closes.poll(500, TimeUnit.MILLISECONDS);
      WsCloseInfo second = closes.poll(500, TimeUnit.MILLISECONDS);
      assertNotNull(first, "root close did not terminate either physical socket");
      assertNotNull(second, "root close leaked the detached physical socket");
      WsCloseInfo previous =
          oldId.equals(first.getConnectionInfo().getConnectionId()) ? first : second;
      WsCloseInfo current = previous == first ? second : first;
      assertEquals(oldId, previous.getConnectionInfo().getConnectionId());
      assertFalse(previous.isClean(), "root close did not abort the old pending close");
      assertInstanceOf(ApiConnectionException.class, previous.getFailure());
      assertEquals(newId, current.getConnectionInfo().getConnectionId());
      assertTrue(current.isClean());
      assertEquals(Integer.valueOf(1000), current.getCode());
      assertEquals("bye", current.getReason());
      assertTrue(replacement.closed.await(3, TimeUnit.SECONDS));
      assertTrue(session.await(WAIT));
      assertEquals(0, probe.terminals.get());
      assertNull(probe.failure);
      releaseClose.countDown();
      assertTrue(old.closed.await(3, TimeUnit.SECONDS));
      assertNull(closes.poll(100, TimeUnit.MILLISECONDS), "old generation reported twice");
    } finally {
      releaseClose.countDown();
    }
  }

  @Test
  void realtimeEarly403FailureCannotUnregisterBeforeSocketPublicationAndRegistration()
      throws Exception {
    assertEarly403RegistrationRemoved(false);
  }

  @Test
  void liveEarly403FailureCannotUnregisterBeforeSocketPublicationAndRegistration()
      throws Exception {
    assertEarly403RegistrationRemoved(true);
  }

  private void assertEarly403RegistrationRemoved(boolean live) throws Exception {
    PublicationExecutor gated = new PublicationExecutor();
    okhttp3.OkHttpClient injected =
        new okhttp3.OkHttpClient.Builder().dispatcher(new okhttp3.Dispatcher(gated)).build();
    client.close();
    client =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .timeout(Duration.ofSeconds(10))
            .maxRetries(0)
            .httpClient(injected)
            .build();
    ExecutorService connector = Executors.newSingleThreadExecutor();
    server.enqueue(new MockResponse().setResponseCode(403));
    Probe probe = new Probe();
    try (Session session = create(live, null)) {
      session.listen(probe);
      Future<?> connecting = connector.submit(session::connect);
      try {
        assertTrue(gated.submitted.await(3, TimeUnit.SECONDS));
        assertNotNull(server.takeRequest(3, TimeUnit.SECONDS));
        Object publicationLock = live ? field(session.live, "pumpLock") : session.rt;
        awaitBlockedOn(gated.worker.get(), publicationLock);
        assertFalse(connecting.isDone(), "socket creation was not paused before publication");
      } finally {
        gated.publish.countDown();
      }
      assertInstanceOf(
          com.alibaba.dashscope.errors.PermissionDeniedException.class,
          assertThrows(ExecutionException.class, () -> connecting.get(3, TimeUnit.SECONDS))
              .getCause());
      assertTrue(gated.finished.await(3, TimeUnit.SECONDS));
      assertTrue(session.await(WAIT));
      assertInstanceOf(com.alibaba.dashscope.errors.PermissionDeniedException.class, probe.failure);
      assertEquals(Collections.singletonList("error"), probe.drain());
      Object registry = field(field(session.real(), "transport"), "standaloneSockets");
      synchronized (registry) {
        assertTrue(
            ((java.util.Map<?, ?>) field(registry, "sockets")).isEmpty(),
            "early 403 left a terminated socket in the root ownership registry");
      }
    } finally {
      gated.publish.countDown();
      connector.shutdownNow();
      assertTrue(connector.awaitTermination(3, TimeUnit.SECONDS));
      injected.dispatcher().executorService().shutdown();
      assertTrue(gated.awaitTermination(3, TimeUnit.SECONDS));
      injected.connectionPool().evictAll();
    }
  }

  private static void awaitBlockedOn(Thread worker, Object monitor) {
    assertNotNull(worker);
    java.lang.management.ThreadMXBean threads =
        java.lang.management.ManagementFactory.getThreadMXBean();
    long deadline = System.nanoTime() + WAIT.toNanos();
    while (System.nanoTime() < deadline) {
      java.lang.management.ThreadInfo info = threads.getThreadInfo(worker.getId());
      if (info != null
          && info.getThreadState() == Thread.State.BLOCKED
          && info.getLockInfo() != null
          && info.getLockInfo().getIdentityHashCode() == System.identityHashCode(monitor)) return;
      Thread.yield();
    }
    fail("actual failure callback did not reach the socket publication monitor");
  }

  private static final class PublicationExecutor
      extends java.util.concurrent.AbstractExecutorService {
    final ExecutorService delegate = Executors.newSingleThreadExecutor();
    final CountDownLatch submitted = new CountDownLatch(1), publish = new CountDownLatch(1);
    final CountDownLatch finished = new CountDownLatch(1);
    final AtomicReference<Thread> worker = new AtomicReference<>();

    @Override
    public void execute(Runnable command) {
      delegate.execute(
          () -> {
            worker.set(Thread.currentThread());
            submitted.countDown();
            try {
              command.run();
            } finally {
              finished.countDown();
            }
          });
      // OkHttp enqueue is inside newWebSocket: retain the real publication monitor until released.
      await(publish);
    }

    @Override
    public void shutdown() {
      delegate.shutdown();
    }

    @Override
    public List<Runnable> shutdownNow() {
      return delegate.shutdownNow();
    }

    @Override
    public boolean isShutdown() {
      return delegate.isShutdown();
    }

    @Override
    public boolean isTerminated() {
      return delegate.isTerminated();
    }

    @Override
    public boolean awaitTermination(long timeout, TimeUnit unit) throws InterruptedException {
      return delegate.awaitTermination(timeout, unit);
    }
  }

  private Session create(boolean live, RequestOptions options) {
    return live
        ? new Session(null, client.audio().live().createSession(liveParams(), options))
        : new Session(client.audio().realtime().createSession(rtParams(), options), null);
  }

  // endSession is a livetranslate-only verb; listener finish/terminal tests use that dialect.
  private Session createLt(RequestOptions options) {
    return new Session(client.audio().realtime().createSession(ltParams(), options), null);
  }

  private Session eager(boolean live, RequestOptions options) {
    return live
        ? new Session(null, client.audio().live().connect(liveParams(), options))
        : new Session(client.audio().realtime().connect(rtParams(), options), null);
  }

  private RealtimeParams rtParams() {
    return RealtimeParams.builder().model("qwen3-omni-flash-realtime").build();
  }

  private RealtimeParams ltParams() {
    return RealtimeParams.builder().model("qwen3.8-livetranslate-flash-realtime").build();
  }

  private QwenLiveParams liveParams() {
    return QwenLiveParams.builder().url(server.url("/live").toString()).build();
  }

  private Peer upgrade() {
    Peer peer = new Peer();
    server.enqueue(new MockResponse().withWebSocketUpgrade(peer));
    return peer;
  }

  private static void await(CountDownLatch latch) {
    try {
      assertTrue(latch.await(5, TimeUnit.SECONDS), "test barrier timed out");
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new AssertionError(e);
    }
  }

  private static void awaitTimedWaiting(Thread thread) {
    assertNotNull(thread, "test worker did not start");
    long deadline = System.nanoTime() + WAIT.toNanos();
    while (thread.getState() != Thread.State.TIMED_WAITING
        && thread.isAlive()
        && System.nanoTime() < deadline) Thread.yield();
    assertEquals(
        Thread.State.TIMED_WAITING, thread.getState(), "test worker did not enter timed wait");
  }

  private static Object field(Object target, String name) throws Exception {
    Field field = target.getClass().getDeclaredField(name);
    field.setAccessible(true);
    return field.get(target);
  }

  private static void rejectSends(Object session) throws Exception {
    Field field = session.getClass().getDeclaredField("socket");
    field.setAccessible(true);
    WebSocket original = (WebSocket) field.get(session);
    field.set(
        session,
        Proxy.newProxyInstance(
            WebSocket.class.getClassLoader(),
            new Class<?>[] {WebSocket.class},
            (proxy, method, args) -> {
              if ("send".equals(method.getName())) return false;
              try {
                return method.invoke(original, args);
              } catch (InvocationTargetException e) {
                throw e.getCause();
              }
            }));
  }

  private static final class Session implements AutoCloseable {
    final RealtimeSession rt;
    final QwenLiveSession live;

    Session(RealtimeSession rt, QwenLiveSession live) {
      this.rt = rt;
      this.live = live;
    }

    Object real() {
      return rt != null ? rt : live;
    }

    void connect() {
      if (rt != null) rt.connect();
      else live.connect();
    }

    void listen(Probe probe) {
      if (rt != null) rt.setListener(probe);
      else live.setListener(probe);
    }

    boolean await(Duration timeout) {
      return rt != null ? rt.awaitCompletion(timeout) : live.awaitCompletion(timeout);
    }

    Iterable<?> pull(boolean typed) {
      return rt != null
          ? (typed ? rt.typedEvents() : rt.events())
          : (typed ? live.typedEvents() : live.events());
    }

    void send() {
      if (rt != null) rt.createResponse();
      else live.createResponse();
    }

    Collection<?> buffer() throws Exception {
      return (Collection<?>) field(real(), "delivered");
    }

    @Override
    public void close() {
      if (rt != null) rt.close();
      else live.close();
    }
  }

  private static final class Probe implements RealtimeListener, QwenLiveListener {
    final BlockingQueue<String> calls = new ArrayBlockingQueue<>(100);
    final Set<Thread> threads = java.util.concurrent.ConcurrentHashMap.newKeySet();
    final AtomicInteger terminals = new AtomicInteger();
    volatile WsConnectionInfo info;
    volatile Throwable failure;
    volatile JsonNode raw;
    volatile byte[] audio;
    volatile String kind;
    volatile Runnable connectedAction = () -> {};
    volatile Runnable dataAction = () -> {};
    volatile Runnable completeAction = () -> {};
    volatile Runnable errorAction = () -> {};

    void record(String value) {
      threads.add(Thread.currentThread());
      calls.add(value);
    }

    @Override
    public void onConnected(WsConnectionInfo info) {
      this.info = info;
      record("connected");
      connectedAction.run();
    }

    @Override
    public void onEvent(RealtimeEvent event) {
      raw = event.getRaw();
      audio = event.getAudio();
      kind = event.getType().name();
      record(event.getWireType());
      dataAction.run();
    }

    @Override
    public void onEvent(QwenLiveEvent event) {
      raw = event.getRaw();
      audio = event.getAudio();
      kind = event.getType().name();
      record(event.getWireType());
      dataAction.run();
    }

    @Override
    public void onComplete() {
      terminals.incrementAndGet();
      record("complete");
      completeAction.run();
    }

    @Override
    public void onError(Throwable error) {
      failure = error;
      terminals.incrementAndGet();
      record("error");
      errorAction.run();
    }

    String next() throws Exception {
      String value = calls.poll(3, TimeUnit.SECONDS);
      assertNotNull(value, "listener failed to deliver");
      return value;
    }

    List<String> drain() {
      List<String> values = new ArrayList<>();
      calls.drainTo(values);
      return values;
    }
  }

  private static final class Peer extends WebSocketListener {
    final CountDownLatch opened = new CountDownLatch(1);
    final CountDownLatch closing = new CountDownLatch(1), closed = new CountDownLatch(1);
    final BlockingQueue<JsonNode> frames = new ArrayBlockingQueue<>(100);
    volatile WebSocket socket;
    volatile Thread ioThread;
    volatile boolean burst, closeAck = true, finishAck = true;
    volatile Runnable closingAction = () -> {};
    volatile String terminalOnUpgrade;

    @Override
    public void onOpen(WebSocket socket, Response response) {
      this.socket = socket;
      ioThread = Thread.currentThread();
      // Client onConnected may precede server onOpen; publish before helpers send the burst.
      opened.countDown();
      if (burst) send("{\"type\":\"session.created\",\"session\":{\"id\":\"burst\"}}");
      if (terminalOnUpgrade != null) {
        send("{\"type\":\"" + terminalOnUpgrade + "\"}");
        socket.close(1000, "done");
      }
    }

    @Override
    public void onMessage(WebSocket socket, String text) {
      JsonNode frame = JsonSupport.readTree(text);
      frames.add(frame);
      if (finishAck && "session.finish".equals(frame.path("type").asText())) finish(false);
      if (closeAck && "session.close".equals(frame.path("type").asText())) finish(true);
    }

    void send(String text) {
      await(opened);
      assertTrue(socket.send(text));
    }

    void close(int code, String reason) {
      await(opened);
      assertTrue(socket.close(code, reason));
    }

    void finish(boolean live) {
      send(
          live
              ? "{\"type\":\"session.closed\",\"reason\":\"done\"}"
              : "{\"type\":\"session.finished\"}");
    }

    JsonNode nextFrame() throws Exception {
      JsonNode frame = frames.poll(3, TimeUnit.SECONDS);
      assertNotNull(frame, "outbound frame never arrived");
      return frame;
    }

    @Override
    public void onClosing(WebSocket socket, int code, String reason) {
      closing.countDown();
      closingAction.run();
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
