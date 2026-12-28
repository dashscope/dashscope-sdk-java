// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.*;

import com.alibaba.dashscope.errors.ApiTimeoutException;
import com.alibaba.dashscope.errors.DashScopeException;
import com.alibaba.dashscope.errors.SdkException;
import com.alibaba.dashscope.resources.audio.RecognitionListener;
import com.alibaba.dashscope.resources.audio.RecognitionSession;
import com.alibaba.dashscope.resources.audio.SynthesisListener;
import com.alibaba.dashscope.resources.audio.SynthesisSession;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.ws.TaskChannel;
import com.alibaba.dashscope.transport.ws.TaskEvent;
import com.alibaba.dashscope.transport.ws.WsConnectionInfo;
import com.alibaba.dashscope.types.audio.AsrResult;
import com.alibaba.dashscope.types.audio.AsrSessionParams;
import com.alibaba.dashscope.types.audio.TtsSessionParams;
import com.fasterxml.jackson.databind.JsonNode;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.SocketPolicy;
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
// Each scripted upgrade owns its peer; default reuse is covered by AudioInternalPoolMockTest.
@SetEnvironmentVariable(key = "DASHSCOPE_HTTP_MAX_KEEPALIVE_CONNECTIONS", value = "0")
@Timeout(20)
class AudioListenerIntegrationTest {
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
            .wsBaseUrl(server.url("/ws").toString())
            .timeout(WAIT)
            .maxRetries(0)
            .build();
  }

  @AfterEach
  void tearDown() throws Exception {
    client.close();
    server.shutdown();
  }

  @Test
  void asrDeliversIncrementallyFiltersHeartbeatMapsUsageAndReleasesHistory() throws Exception {
    Peer peer = upgrade();
    Probe probe = new Probe();
    try (Session session = session(true, RequestOptions.builder().wsQueueCapacity(2).build())) {
      session.listen(probe);
      session.start();
      assertEquals("connected", probe.next());
      assertSame(session.channel().connectionInfo(), probe.info);
      peer.send(
          session.id(),
          "result-generated",
          "{\"output\":{\"sentence\":{\"text\":\"\",\"heartbeat\":true}}}");
      for (int i = 0; i < 12; i++) {
        peer.result(session.id(), "word-" + i);
        assertEquals("word-" + i, probe.next());
      }
      assertEquals(7, probe.result.getUsage().getTotalTokens());
      session.stop();
      assertTrue(session.await(WAIT));
      assertEquals("complete", probe.next());
      assertEquals(3, session.asr.getUsage().getTotalTokens());
      assertTrue(session.buffer().isEmpty(), "listener retained ASR replay history");
      assertNull(probe.failure);
    }
  }

  @Test
  void ttsDeliversAudioAndTextInWireOrderBeforeStopWithoutFilteredDrops() throws Exception {
    Peer peer = upgrade();
    Probe probe = new Probe();
    try (Session session = session(false, RequestOptions.NONE)) {
      session.listen(probe);
      session.start();
      assertEquals("connected", probe.next());
      peer.socket.send(ByteString.of((byte) 1, (byte) 2));
      peer.send(session.id(), "result-generated", "{\"output\":{\"text\":\"mark\"}}");
      peer.socket.send(ByteString.of((byte) 3));
      assertEquals("audio:[1, 2]", probe.next());
      assertEquals("result-generated", probe.next());
      assertEquals("audio:[3]", probe.next());
      session.stop();
      assertTrue(session.await(WAIT));
      assertEquals("task-finished", probe.next());
      assertEquals("complete", probe.next());
      assertTrue(session.buffer().isEmpty());
      assertEquals(1, probe.threads.size(), "callbacks were not serial on one worker");
    }
  }

  @Test
  void listenerAndPullClaimsRejectMixingAtAccessorsEvenWithoutIteration() throws Exception {
    for (boolean asr : new boolean[] {true, false}) {
      for (boolean raw : new boolean[] {true, false}) {
        try (Session session = session(asr, RequestOptions.NONE)) {
          session.pull(raw);
          assertThrows(SdkException.class, () -> session.listen(new Probe()));
        }
        try (Session session = session(asr, RequestOptions.NONE)) {
          session.listen(new Probe());
          assertThrows(SdkException.class, () -> session.pull(raw));
        }
        try (Session session = session(asr, RequestOptions.NONE)) {
          session.pull(raw).iterator();
          assertThrows(SdkException.class, () -> session.listen(new Probe()));
        }
      }
    }
  }

  @Test
  void registrationRequiresNonNullAndCannotReplaceAfterConnecting() throws Exception {
    for (boolean asr : new boolean[] {true, false}) {
      upgrade();
      try (Session session = session(asr, RequestOptions.NONE)) {
        assertThrows(NullPointerException.class, () -> session.listen(null));
        session.listen(new Probe());
        session.start();
        assertThrows(SdkException.class, () -> session.listen(new Probe()));
      }
      upgrade();
      try (Session session = session(asr, RequestOptions.NONE)) {
        session.start();
        assertThrows(SdkException.class, () -> session.listen(new Probe()));
        assertThrows(SdkException.class, () -> session.await(Duration.ZERO));
      }
    }
  }

  @Test
  void pendingHandshakeAlreadyFreezesRegistrationAndCloseSuppressesTerminalCallbacks()
      throws Exception {
    for (boolean asr : new boolean[] {true, false}) {
      server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE));
      Probe probe = new Probe();
      try (Session session = session(asr, RequestOptions.NONE)) {
        session.listen(probe);
        CountDownLatch exited = new CountDownLatch(1);
        Thread starter =
            new Thread(
                () -> {
                  try {
                    session.start();
                  } catch (RuntimeException expected) {
                  } finally {
                    exited.countDown();
                  }
                });
        starter.start();
        try {
          assertNotNull(server.takeRequest(3, TimeUnit.SECONDS));
          assertThrows(SdkException.class, () -> session.listen(new Probe()));
        } finally {
          session.close();
          assertTrue(exited.await(3, TimeUnit.SECONDS));
          starter.join(3000);
        }
        assertTrue(session.await(WAIT));
        assertTrue(probe.calls.isEmpty());
        assertEquals(0, probe.terminals.get());
      }
    }
  }

  @Test
  void handshakeAndSynchronousStartFailuresNotifyErrorWithoutConnected() throws Exception {
    for (boolean asr : new boolean[] {true, false}) {
      for (boolean sync : new boolean[] {true, false}) {
        if (!sync) server.enqueue(new MockResponse().setResponseCode(403));
        Probe probe = new Probe();
        RequestOptions options =
            sync ? RequestOptions.builder().apiKey("").build() : RequestOptions.NONE;
        try (Session session = session(asr, options)) {
          session.listen(probe);
          RuntimeException failure = assertThrows(RuntimeException.class, session::start);
          assertTrue(session.await(WAIT));
          assertSame(failure, probe.failure);
          assertEquals(Collections.singletonList("error"), probe.drain());
          assertEquals(1, probe.terminals.get());
        }
      }
    }
  }

  @Test
  void taskFailureBeforeStartedNotifiesErrorAndNeverConnected() throws Exception {
    for (boolean asr : new boolean[] {true, false}) {
      Peer peer = upgrade();
      peer.failRun = true;
      Probe probe = new Probe();
      try (Session session = session(asr, RequestOptions.NONE)) {
        session.listen(probe);
        RuntimeException failure = assertThrows(RuntimeException.class, session::start);
        assertTrue(session.await(WAIT));
        assertSame(failure, probe.failure);
        assertEquals(Collections.singletonList("error"), probe.drain());
      }
    }
  }

  @Test
  void taskAndTransportFailuresCloseAndNotifyExactlyOnce() throws Exception {
    for (boolean asr : new boolean[] {true, false}) {
      for (int kind = 0; kind < 3; kind++) {
        Peer peer = upgrade();
        Probe probe = new Probe();
        try (Session session = session(asr, RequestOptions.NONE)) {
          session.listen(probe);
          session.start();
          assertEquals("connected", probe.next());
          if (kind == 0) peer.fail(session.id());
          else if (kind == 1) peer.socket.send("{invalid-json");
          else peer.socket.close(1000, "unexpected");
          assertTrue(session.await(WAIT));
          assertNotNull(probe.failure);
          assertEquals(Collections.singletonList("error"), probe.drain());
          assertEquals(1, probe.terminals.get());
          assertTrue(peer.closed.await(3, TimeUnit.SECONDS));
        }
      }
    }
  }

  @Test
  void senderFailuresNotifyOriginalErrorInsteadOfCloseCancellation() throws Exception {
    for (boolean asr : new boolean[] {true, false}) {
      for (int operation = 0; operation < (asr ? 3 : 4); operation++) {
        Peer peer = upgrade();
        Probe probe = new Probe();
        try (Session session = session(asr, RequestOptions.NONE)) {
          session.listen(probe);
          session.start();
          assertEquals("connected", probe.next());
          rejectSends(session.channel());
          final int op = operation;
          RuntimeException failure = assertThrows(RuntimeException.class, () -> session.send(op));
          assertTrue(session.await(WAIT));
          assertSame(failure, probe.failure);
          assertEquals(Collections.singletonList("error"), probe.drain());
          assertTrue(peer.closed.await(3, TimeUnit.SECONDS));
        }
      }
    }
  }

  @Test
  void stopTimeoutNotifiesErrorAndWakesListenerReceive() throws Exception {
    for (boolean asr : new boolean[] {true, false}) {
      Peer peer = upgrade();
      peer.finish = false;
      Probe probe = new Probe();
      try (Session session = session(asr, RequestOptions.NONE)) {
        session.listen(probe);
        session.start();
        assertEquals("connected", probe.next());
        RuntimeException failure =
            assertThrows(ApiTimeoutException.class, () -> session.stop(Duration.ofMillis(100)));
        assertTrue(session.await(WAIT));
        assertSame(failure, probe.failure);
        assertEquals(Collections.singletonList("error"), probe.drain());
      }
    }
  }

  @Test
  void connectedAndDataCallbackFailuresCloseDefaultBinaryLane() throws Exception {
    for (boolean asr : new boolean[] {true, false}) {
      for (boolean connected : new boolean[] {true, false}) {
        Peer peer = upgrade();
        RuntimeException failure = new IllegalArgumentException("listener broke");
        Probe probe = new Probe();
        if (connected)
          probe.connectedAction =
              () -> {
                throw failure;
              };
        else
          probe.dataAction =
              () -> {
                throw failure;
              };
        try (Session session = session(asr, RequestOptions.NONE)) {
          session.listen(probe);
          session.start();
          assertEquals("connected", probe.next());
          if (!connected) peer.data(session);
          assertTrue(session.await(WAIT));
          assertSame(failure, probe.failure);
          assertEquals(1, probe.terminals.get());
          assertTrue(peer.closed.await(3, TimeUnit.SECONDS));
          assertNull(session.channel(), "failed callback retained its lease");
        }
      }
    }
  }

  @Test
  void slowCallbackDoesNotBlockStopAndCompletionWaitIncludesFinalCallback() throws Exception {
    for (boolean asr : new boolean[] {true, false}) {
      Peer peer = upgrade();
      Probe probe = new Probe();
      CountDownLatch entered = new CountDownLatch(1);
      CountDownLatch release = new CountDownLatch(1);
      CountDownLatch finalEntered = new CountDownLatch(1);
      CountDownLatch finalRelease = new CountDownLatch(1);
      probe.dataAction =
          () -> {
            entered.countDown();
            await(release);
          };
      probe.completeAction =
          () -> {
            finalEntered.countDown();
            await(finalRelease);
          };
      try (Session session = session(asr, RequestOptions.NONE)) {
        session.listen(probe);
        session.start();
        assertEquals("connected", probe.next());
        peer.data(session);
        try {
          assertTrue(entered.await(3, TimeUnit.SECONDS));
          peer.data(session);
          peer.data(session);
          session.stop();
          assertFalse(session.await(Duration.ZERO), "stop waited for all callbacks");
          assertFalse(session.buffer().isEmpty(), "stop bypassed the listener buffer");
          release.countDown();
          assertTrue(finalEntered.await(3, TimeUnit.SECONDS));
          assertFalse(session.await(Duration.ZERO), "await excluded terminal callback");
        } finally {
          release.countDown();
          finalRelease.countDown();
        }
        assertTrue(session.await(WAIT));
        assertTrue(session.buffer().isEmpty());
        assertNull(probe.failure);
        assertEquals(
            asr
                ? Arrays.asList("data", "data", "data", "complete")
                : Arrays.asList("audio:[9]", "audio:[9]", "audio:[9]", "task-finished", "complete"),
            probe.drain(),
            "completion preceded buffered data delivery");
      }
    }
  }

  @Test
  void stopInsideDataCallbackPumpsWithoutDeadlockAndSelfAwaitRejects() throws Exception {
    for (boolean asr : new boolean[] {true, false}) {
      Peer peer = upgrade();
      Probe probe = new Probe();
      try (Session session = session(asr, RequestOptions.NONE)) {
        probe.dataAction =
            () -> {
              assertThrows(IllegalStateException.class, () -> session.await(Duration.ZERO));
              session.stop();
            };
        session.listen(probe);
        session.start();
        assertEquals("connected", probe.next());
        peer.data(session);
        assertTrue(session.await(WAIT));
        assertNull(probe.failure);
        assertEquals(1, probe.terminals.get());
        assertEquals("complete", probe.drain().get(asr ? 1 : 2));
      }
    }
  }

  @Test
  void explicitCloseIncludingInsideCallbacksSuppressesTerminalAndClearsBuffers() throws Exception {
    for (boolean asr : new boolean[] {true, false}) {
      for (int location = 0; location < 3; location++) {
        Peer peer = upgrade();
        Probe probe = new Probe();
        try (Session session = session(asr, RequestOptions.NONE)) {
          if (location == 1) probe.connectedAction = session::close;
          if (location == 2) probe.dataAction = session::close;
          session.listen(probe);
          session.start();
          assertEquals("connected", probe.next());
          if (location == 0) session.close();
          if (location == 2) peer.data(session);
          assertTrue(session.await(WAIT));
          assertEquals(0, probe.terminals.get());
          assertTrue(session.buffer().isEmpty());
          assertTrue(peer.closed.await(3, TimeUnit.SECONDS));
        }
      }
    }
  }

  @Test
  void explicitCloseWinsOverBufferedCompletionAndLaterCallbackException() throws Exception {
    for (boolean asr : new boolean[] {true, false}) {
      Peer peer = upgrade();
      Probe probe = new Probe();
      CountDownLatch entered = new CountDownLatch(1);
      CountDownLatch release = new CountDownLatch(1);
      probe.dataAction =
          () -> {
            entered.countDown();
            await(release);
            throw new IllegalArgumentException("callback failed after explicit close");
          };
      try (Session session = session(asr, RequestOptions.NONE)) {
        session.listen(probe);
        session.start();
        assertEquals("connected", probe.next());
        peer.data(session);
        try {
          assertTrue(entered.await(3, TimeUnit.SECONDS));
          peer.data(session);
          session.stop();
          session.close();
          assertTrue(session.buffer().isEmpty());
          assertFalse(session.await(Duration.ZERO));
        } finally {
          release.countDown();
        }
        assertTrue(session.await(WAIT));
        assertEquals(Collections.singletonList(asr ? "data" : "audio:[9]"), probe.drain());
        assertEquals(0, probe.terminals.get());
      }
    }
  }

  @Test
  void failingErrorCallbackIsTerminalAndDoesNotRecursivelyNotify() throws Exception {
    for (boolean asr : new boolean[] {true, false}) {
      Peer peer = upgrade();
      Probe probe = new Probe();
      probe.errorAction =
          () -> {
            throw new IllegalArgumentException("error callback");
          };
      try (Session session = session(asr, RequestOptions.NONE)) {
        session.listen(probe);
        session.start();
        assertEquals("connected", probe.next());
        peer.fail(session.id());
        assertTrue(session.await(WAIT));
        assertEquals(Collections.singletonList("error"), probe.drain());
        assertEquals(1, probe.terminals.get());
        assertNotNull(probe.failure);
        assertTrue(peer.closed.await(3, TimeUnit.SECONDS));
      }
    }
  }

  @Test
  void slowListenerOverflowRemainsBoundedAndFailsLoudly() throws Exception {
    for (boolean asr : new boolean[] {true, false}) {
      Peer peer = upgrade();
      Probe probe = new Probe();
      CountDownLatch entered = new CountDownLatch(1);
      CountDownLatch release = new CountDownLatch(1);
      probe.dataAction =
          () -> {
            entered.countDown();
            await(release);
          };
      try (Session session = session(asr, RequestOptions.builder().wsQueueCapacity(2).build())) {
        session.listen(probe);
        session.start();
        assertEquals("connected", probe.next());
        peer.data(session);
        try {
          assertTrue(entered.await(3, TimeUnit.SECONDS));
          for (int i = 0; i < 20; i++) peer.data(session);
          assertTrue(
              peer.closed.await(3, TimeUnit.SECONDS), "unread overflow did not close socket");
          SdkException failure =
              (SdkException)
                  field(AudioTestChannels.physical(session.channel()), "terminalFailure");
          assertEquals("sdk.ws.QueueCapacityExceeded", failure.getCode());
          assertTrue(session.buffer().size() <= 2);
        } finally {
          release.countDown();
        }
        assertTrue(session.await(WAIT));
        assertEquals("sdk.ws.QueueCapacityExceeded", ((SdkException) probe.failure).getCode());
        assertEquals(1, probe.terminals.get());
      }
    }
  }

  @Test
  @SetEnvironmentVariable(key = "DASHSCOPE_HTTP_MAX_KEEPALIVE_CONNECTIONS", value = "20")
  void sequentialListenersReusePhysicalSnapshotAndReleaseBothBinaryLanes() throws Exception {
    upgrade();
    WsConnectionInfo first = null;
    {
      for (boolean asr : new boolean[] {true, false, true, false}) {
        Probe probe = new Probe();
        try (Session session = session(asr, RequestOptions.NONE)) {
          session.listen(probe);
          session.start();
          assertEquals("connected", probe.next());
          if (first == null) first = probe.info;
          else assertSame(first, probe.info);
          session.stop();
          assertTrue(session.await(WAIT));
          assertNull(probe.failure);
        }
      }
      assertEquals(1, server.getRequestCount());
    }
  }

  @Test
  @SetEnvironmentVariable(key = "DASHSCOPE_HTTP_MAX_KEEPALIVE_CONNECTIONS", value = "20")
  void asrRestartWaitsForOldCompletionThenUsesNewGenerationWithoutOldWorkerCleanup()
      throws Exception {
    Peer peer = upgrade();
    Probe probe = new Probe();
    CountDownLatch finalEntered = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    probe.completeAction =
        () -> {
          finalEntered.countDown();
          await(release);
        };
    try (Session session = session(true, RequestOptions.NONE)) {
      session.listen(probe);
      session.start();
      assertEquals("connected", probe.next());
      session.stop();
      try {
        assertTrue(finalEntered.await(3, TimeUnit.SECONDS));
        assertThrows(SdkException.class, session::start);
      } finally {
        release.countDown();
      }
      assertTrue(session.await(WAIT));
      assertEquals("complete", probe.next());
      probe.completeAction = () -> {};
      session.start();
      assertEquals("connected", probe.next());
      peer.result(session.id(), "new-task");
      assertEquals("new-task", probe.next());
      session.stop();
      assertTrue(session.await(WAIT));
      assertEquals("complete", probe.next());
      assertNull(probe.failure);
      assertEquals(1, server.getRequestCount());
    }
  }

  @Test
  void restartFromCallbackRejectsWithSessionIllegalStateWithoutFailingDelivery() throws Exception {
    Peer peer = upgrade();
    Probe probe = new Probe();
    AtomicInteger rejections = new AtomicInteger();
    try (Session session = session(true, RequestOptions.NONE)) {
      Runnable attempt =
          () -> {
            assertEquals(
                "sdk.ws.IllegalState", assertThrows(SdkException.class, session::start).getCode());
            rejections.incrementAndGet();
          };
      probe.dataAction = attempt;
      probe.completeAction = attempt;
      session.listen(probe);
      session.start();
      assertEquals("connected", probe.next());
      peer.data(session);
      assertEquals("data", probe.next());
      session.stop();
      assertTrue(session.await(WAIT));
      assertNull(probe.failure);
      assertEquals(Arrays.asList("complete"), probe.drain());
      assertEquals(2, rejections.get(), "terminal callback assertions were swallowed");
    }
  }

  @Test
  void ttsTextCallbackFailureClosesAndNotifiesOriginalError() throws Exception {
    Peer peer = upgrade();
    Probe probe = new Probe();
    RuntimeException failure = new IllegalArgumentException("text callback");
    probe.eventAction =
        () -> {
          throw failure;
        };
    try (Session session = session(false, RequestOptions.NONE)) {
      session.listen(probe);
      session.start();
      assertEquals("connected", probe.next());
      peer.send(session.id(), "result-generated", "{\"output\":{\"text\":\"mark\"}}");
      assertTrue(session.await(WAIT));
      assertSame(failure, probe.failure);
      assertEquals(Arrays.asList("result-generated", "error"), probe.drain());
      assertTrue(peer.closed.await(3, TimeUnit.SECONDS));
    }
  }

  @Test
  void connectedCallbackCanStopWithoutAwaitingItsOwnWorker() throws Exception {
    for (boolean asr : new boolean[] {true, false}) {
      upgrade();
      Probe probe = new Probe();
      try (Session session = session(asr, RequestOptions.NONE)) {
        probe.connectedAction = session::stop;
        session.listen(probe);
        session.start();
        assertTrue(session.await(WAIT));
        assertEquals(
            asr
                ? Arrays.asList("connected", "complete")
                : Arrays.asList("connected", "task-finished", "complete"),
            probe.drain());
        assertNull(probe.failure);
      }
    }
  }

  @Test
  void requestOptionsCallbackQueueDoesNotDelayOrOrderListenerData() throws Exception {
    for (boolean asr : new boolean[] {true, false}) {
      Peer peer = upgrade();
      Probe probe = new Probe();
      CountDownLatch optionEntered = new CountDownLatch(1);
      CountDownLatch release = new CountDownLatch(1);
      RequestOptions options =
          RequestOptions.builder()
              .onConnected(
                  info -> {
                    optionEntered.countDown();
                    await(release);
                  })
              .build();
      try (Session session = session(asr, options)) {
        session.listen(probe);
        session.start();
        try {
          assertTrue(optionEntered.await(3, TimeUnit.SECONDS));
          assertEquals("connected", probe.next());
          peer.data(session);
          assertEquals(asr ? "data" : "audio:[9]", probe.next());
          session.stop();
          assertTrue(session.await(WAIT));
          assertNull(probe.failure);
        } finally {
          release.countDown();
        }
      }
    }
  }

  @Test
  void terminalCallbackExceptionDoesNotRecursivelyNotifyError() throws Exception {
    for (boolean asr : new boolean[] {true, false}) {
      upgrade();
      Probe probe = new Probe();
      probe.completeAction =
          () -> {
            throw new IllegalArgumentException("terminal");
          };
      try (Session session = session(asr, RequestOptions.NONE)) {
        session.listen(probe);
        session.start();
        assertEquals("connected", probe.next());
        session.stop();
        assertTrue(session.await(WAIT));
        assertEquals(1, probe.terminals.get());
        assertNull(probe.failure);
      }
    }
  }

  @Test
  void asrPeerTerminalCallbackStopAfterTerminalAndPeerClosePreservesPendingResults()
      throws Exception {
    assertPeerTerminalTerminalCloseRace(true, false, "task-finished");
  }

  @Test
  void ttsPeerTerminalCallbackStopAfterTerminalAndPeerClosePreservesPendingAudioAndText()
      throws Exception {
    assertPeerTerminalTerminalCloseRace(false, false, "task-finished");
  }

  @Test
  void ttsPeerTerminalCallbackCancelAfterTerminalAndPeerClosePreservesPendingAudioAndText()
      throws Exception {
    assertPeerTerminalTerminalCloseRace(false, true, "task-finished");
  }

  @Test
  void asrPeerTerminalCallbackStopAfterTaskFailedAndPeerClosePreservesBusinessError()
      throws Exception {
    assertPeerTerminalTerminalCloseRace(true, false, "task-failed");
  }

  @Test
  void ttsPeerTerminalCallbackStopAfterTaskFailedAndPeerClosePreservesBusinessError()
      throws Exception {
    assertPeerTerminalTerminalCloseRace(false, false, "task-failed");
  }

  @Test
  void ttsPeerTerminalCallbackCancelAfterTaskFailedAndPeerClosePreservesBusinessError()
      throws Exception {
    assertPeerTerminalTerminalCloseRace(false, true, "task-failed");
  }

  @Test
  void asrPeerTerminalCallbackStopAfterPeerCloseWithoutTerminalStillFails() throws Exception {
    assertPeerTerminalTerminalCloseRace(true, false, null);
  }

  @Test
  void ttsPeerTerminalCallbackStopAfterPeerCloseWithoutTerminalStillFails() throws Exception {
    assertPeerTerminalTerminalCloseRace(false, false, null);
  }

  @Test
  void ttsPeerTerminalCallbackCancelAfterPeerCloseWithoutTerminalStillFails() throws Exception {
    assertPeerTerminalTerminalCloseRace(false, true, null);
  }

  @Test
  void defaultCallbackFinishPumpsReceivedTerminalWithoutWritingToOpenPeer() throws Exception {
    for (String terminalEvent : Arrays.asList("task-finished", "task-failed")) {
      assertPeerTerminalTerminalRace(true, false, terminalEvent, false);
      assertPeerTerminalTerminalRace(false, false, terminalEvent, false);
      assertPeerTerminalTerminalRace(false, true, terminalEvent, false);
    }
  }

  private void assertPeerTerminalTerminalCloseRace(
      boolean asr, boolean cancel, String terminalEvent) throws Exception {
    assertPeerTerminalTerminalRace(asr, cancel, terminalEvent, true);
  }

  private void assertPeerTerminalTerminalRace(
      boolean asr, boolean cancel, String terminalEvent, boolean closePeer) throws Exception {
    Peer peer = upgrade();
    peer.finish = false;
    Probe probe = new Probe();
    CountDownLatch entered = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    CountDownLatch callbackExited = new CountDownLatch(1);
    java.util.concurrent.atomic.AtomicReference<RuntimeException> callbackFailure =
        new java.util.concurrent.atomic.AtomicReference<>();
    try (Session session = session(asr, RequestOptions.NONE)) {
      probe.dataAction =
          () -> {
            probe.dataAction = () -> {};
            entered.countDown();
            await(release);
            try {
              if (cancel) session.tts.cancel(WAIT);
              else session.stop();
            } catch (RuntimeException failure) {
              callbackFailure.set(failure);
              throw failure;
            } finally {
              callbackExited.countDown();
            }
          };
      session.listen(probe);
      session.start();
      assertEquals("connected", probe.next());
      TaskChannel channel = session.channel();
      assertFalse(channel.isTerminalReceived());
      peer.data(session);
      try {
        assertTrue(entered.await(3, TimeUnit.SECONDS));
        peer.data(session);
        if (!asr)
          peer.send(session.id(), "result-generated", "{\"output\":{\"text\":\"pending\"}}");
        peer.data(session);
        if ("task-failed".equals(terminalEvent)) peer.fail(session.id());
        else if (terminalEvent != null) {
          peer.send(session.id(), terminalEvent, "{\"output\":{},\"usage\":{\"total_tokens\":3}}");
        }
        if (terminalEvent != null) awaitQueuedTerminal(channel, terminalEvent);
        if (closePeer) {
          assertTrue(peer.socket.close(1000, "terminal then close"));
          assertTrue(peer.closed.await(3, TimeUnit.SECONDS), "peer close handshake did not finish");
          java.util.concurrent.atomic.AtomicBoolean peerClosed =
              (java.util.concurrent.atomic.AtomicBoolean) field(channel, "peerClosed");
          long deadline = System.nanoTime() + WAIT.toNanos();
          while (!peerClosed.get() && System.nanoTime() < deadline) Thread.yield();
          assertTrue(peerClosed.get(), "default transport did not observe peer close");
          // Without a terminal the handle stays registered, so the demux close marker reaches
          // its inbox; only that routing sets closed, the gate for the IllegalState send barrier
          // below. (With a terminal the handle is unregistered before the close broadcast, so
          // the pre-close awaitQueuedTerminal above is the barrier instead.)
          if (terminalEvent == null) {
            Collection<?> closeBarrier = (Collection<?>) field(channel, "inbox");
            java.util.function.Predicate<Object> demuxedClose =
                item -> ((TaskEvent) item).getKind() == TaskEvent.Kind.CLOSED;
            awaitCondition(
                () -> closeBarrier.stream().anyMatch(demuxedClose),
                "demux did not route the peer close before the send barrier");
          }
        } else {
          awaitQueuedTerminal(channel, terminalEvent);
        }
        // The paused callback prevents the session pump from consuming the genuine terminal.
        Collection<?> inbox = (Collection<?>) field(channel, "inbox");
        assertEquals(
            terminalEvent != null,
            inbox.stream()
                .anyMatch(
                    item -> {
                      TaskEvent event = (TaskEvent) item;
                      return "task-finished".equals(event.getEvent())
                          || "task-failed".equals(event.getEvent());
                    }),
            "genuine terminal receipt barrier");
        assertEquals(terminalEvent != null, channel.isTerminalReceived());
        assertFalse((Boolean) field(session.real(), "terminal"));
        assertEquals(
            1, callbackExited.getCount(), "callback stopped before the receive/close barrier");
        if (closePeer) {
          assertEquals(
              "sdk.ws.IllegalState",
              assertThrows(
                      SdkException.class,
                      () -> ((TaskChannel) AudioTestChannels.handle(channel)).sendText("{}"))
                  .getCode());
          assertEquals(
              "sdk.ws.IllegalState",
              assertThrows(
                      SdkException.class,
                      () ->
                          ((TaskChannel) AudioTestChannels.handle(channel))
                              .sendBinary(java.nio.ByteBuffer.wrap(new byte[] {1})))
                  .getCode());
        }
      } finally {
        release.countDown();
      }
      assertTrue(session.await(WAIT));
      assertEquals(0, callbackExited.getCount());
      assertEquals(1, probe.terminals.get());
      if ("task-finished".equals(terminalEvent)) {
        assertNull(callbackFailure.get(), "callback finish replaced the received success");
        assertNull(probe.failure);
        assertEquals(
            asr
                ? Arrays.asList("data", "data", "data", "complete")
                : Arrays.asList(
                    "audio:[9]",
                    "audio:[9]",
                    "result-generated",
                    "audio:[9]",
                    "task-finished",
                    "complete"),
            probe.drain());
        assertEquals(
            3,
            asr
                ? session.asr.getUsage().getTotalTokens()
                : session.tts.getUsage().getTotalTokens());
      } else {
        assertNotNull(callbackFailure.get());
        assertSame(callbackFailure.get(), probe.failure);
        assertEquals(
            terminalEvent == null ? "sdk.ws.IllegalState" : "DecodingError",
            ((DashScopeException) probe.failure).getCode());
        if (terminalEvent != null) {
          assertEquals(
              "task-failed",
              asr
                  ? session.asr.getLastResponse().getEvent()
                  : session.tts.getLastResponse().getEvent());
          assertTrue(probe.failure.getMessage().contains("decode failed"));
        }
        assertEquals(Arrays.asList(asr ? "data" : "audio:[9]", "error"), probe.drain());
      }
      assertTrue(session.buffer().isEmpty());
      if (!closePeer) assertNoLateWrites(peer);
    } finally {
      release.countDown();
    }
  }

  @Test
  @SetEnvironmentVariable(key = "DASHSCOPE_HTTP_MAX_KEEPALIVE_CONNECTIONS", value = "20")
  void asrDefaultCallbackStopRacingExternalStopPreservesPendingResults() throws Exception {
    assertDefaultTerminalRace(true, 0, false);
  }

  @Test
  @SetEnvironmentVariable(key = "DASHSCOPE_HTTP_MAX_KEEPALIVE_CONNECTIONS", value = "20")
  void ttsDefaultCallbackStopRacingExternalStopPreservesPendingAudioAndText() throws Exception {
    assertDefaultTerminalRace(false, 0, false);
  }

  @Test
  @SetEnvironmentVariable(key = "DASHSCOPE_HTTP_MAX_KEEPALIVE_CONNECTIONS", value = "20")
  void asrDefaultCallbackStopDrainsSpontaneousTerminal() throws Exception {
    assertDefaultTerminalRace(true, -1, false);
  }

  @Test
  @SetEnvironmentVariable(key = "DASHSCOPE_HTTP_MAX_KEEPALIVE_CONNECTIONS", value = "20")
  void ttsDefaultCallbackStopDrainsSpontaneousTerminal() throws Exception {
    assertDefaultTerminalRace(false, -1, false);
  }

  @Test
  @SetEnvironmentVariable(key = "DASHSCOPE_HTTP_MAX_KEEPALIVE_CONNECTIONS", value = "20")
  void ttsDefaultCallbackStopRacingCancelPreservesPendingAudioAndText() throws Exception {
    assertDefaultTerminalRace(false, 1, false);
  }

  @Test
  @SetEnvironmentVariable(key = "DASHSCOPE_HTTP_MAX_KEEPALIVE_CONNECTIONS", value = "20")
  void asrDefaultCallbackStopReportsPendingTaskFailedInsteadOfDetachedSendError() throws Exception {
    assertDefaultTerminalRace(true, -1, true);
  }

  @Test
  @SetEnvironmentVariable(key = "DASHSCOPE_HTTP_MAX_KEEPALIVE_CONNECTIONS", value = "20")
  void ttsDefaultCallbackStopReportsPendingTaskFailedInsteadOfDetachedSendError() throws Exception {
    assertDefaultTerminalRace(false, -1, true);
  }

  private void assertDefaultTerminalRace(boolean asr, int externalOperation, boolean failed)
      throws Exception {
    Peer peer = upgrade();
    peer.finish = false;
    Probe probe = new Probe();
    CountDownLatch entered = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    CountDownLatch callbackExited = new CountDownLatch(1);
    ExecutorService executor = Executors.newSingleThreadExecutor();
    try (Session session = session(asr, RequestOptions.NONE)) {
      probe.dataAction =
          () -> {
            probe.dataAction = () -> {};
            entered.countDown();
            await(release);
            try {
              session.stop();
            } finally {
              callbackExited.countDown();
            }
          };
      session.listen(probe);
      session.start();
      assertEquals("connected", probe.next());
      TaskChannel handle = session.channel();
      assertFalse(handle.isTerminalReceived());
      ReentrantLock receiveLock = (ReentrantLock) field(session.real(), "receiveLock");
      peer.data(session);
      assertTrue(entered.await(3, TimeUnit.SECONDS));
      Thread worker = probe.threads.iterator().next();
      Future<RuntimeException> external = null;
      // Hold only the session receiver, never the real transport reader. Neither stop can consume
      // the genuine terminal before the callback's finish send encounters transport detachment.
      receiveLock.lock();
      try {
        if (externalOperation >= 0) {
          external =
              executor.submit(
                  () -> {
                    try {
                      if (externalOperation == 1) session.tts.cancel(WAIT);
                      else session.stop();
                      return null;
                    } catch (RuntimeException failure) {
                      return failure;
                    }
                  });
          JsonNode finish = peer.finishes.poll(3, TimeUnit.SECONDS);
          assertNotNull(finish, "external finish never reached the real peer");
          assertEquals(session.id(), finish.path("header").path("task_id").asText());
          assertEquals(
              externalOperation == 1 ? "cancel" : "",
              finish.path("payload").path("input").path("directive").asText());
        }
        peer.data(session);
        if (!asr)
          peer.send(session.id(), "result-generated", "{\"output\":{\"text\":\"pending\"}}");
        peer.data(session);
        if (failed) peer.fail(session.id());
        else
          peer.send(
              session.id(), "task-finished", "{\"output\":{},\"usage\":{\"total_tokens\":3}}");
        // Observe actual transport receipt while both session pumps are blocked.
        awaitQueuedTerminal(handle, failed ? "task-failed" : "task-finished");
        assertTrue(handle.isTerminalReceived());
        assertFalse((Boolean) field(session.real(), "terminal"));
        assertEquals(
            "sdk.ws.IllegalState",
            assertThrows(
                    SdkException.class,
                    () -> ((TaskChannel) AudioTestChannels.handle(handle)).sendText("{}"))
                .getCode());
        assertEquals(
            "sdk.ws.IllegalState",
            assertThrows(
                    SdkException.class,
                    () ->
                        ((TaskChannel) AudioTestChannels.handle(handle))
                            .sendBinary(java.nio.ByteBuffer.wrap(new byte[] {1})))
                .getCode());
        release.countDown();
        long deadline = System.nanoTime() + WAIT.toNanos();
        while (!receiveLock.hasQueuedThread(worker)
            && callbackExited.getCount() != 0
            && System.nanoTime() < deadline) {
          Thread.yield();
        }
        assertTrue(
            receiveLock.hasQueuedThread(worker) || callbackExited.getCount() == 0,
            "callback neither attempted to pump nor exited its stop");
      } finally {
        release.countDown();
        receiveLock.unlock();
      }
      if (external != null) assertNull(external.get(3, TimeUnit.SECONDS), "external stop failed");
      assertTrue(session.await(WAIT));
      assertEquals(0, callbackExited.getCount());
      assertEquals(1, probe.terminals.get());
      if (failed) {
        assertNotNull(probe.failure);
        assertEquals("DecodingError", ((DashScopeException) probe.failure).getCode());
        assertEquals(
            "task-failed",
            asr
                ? session.asr.getLastResponse().getEvent()
                : session.tts.getLastResponse().getEvent());
        assertEquals(Arrays.asList(asr ? "data" : "audio:[9]", "error"), probe.drain());
      } else {
        assertNull(probe.failure);
        assertEquals(
            asr
                ? Arrays.asList("data", "data", "data", "complete")
                : Arrays.asList(
                    "audio:[9]",
                    "audio:[9]",
                    "result-generated",
                    "audio:[9]",
                    "task-finished",
                    "complete"),
            probe.drain());
        assertTrue(session.buffer().isEmpty());
      }
      Peer laterPeer = failed ? upgrade() : peer;
      laterPeer.finish = true;
      Probe next = new Probe();
      try (Session later = session(asr, RequestOptions.NONE)) {
        later.listen(next);
        later.start();
        assertEquals("connected", next.next());
        if (failed) assertNotSame(probe.info, next.info);
        else assertSame(probe.info, next.info);
        laterPeer.data(later);
        assertEquals(asr ? "data" : "audio:[9]", next.next());
        later.stop();
        assertTrue(later.await(WAIT));
        assertNull(next.failure);
        assertEquals(1, next.terminals.get());
      }
      assertEquals(
          failed ? 2 : 1,
          server.getRequestCount(),
          "only a successfully consumed task may reuse its physical connection");
    } finally {
      release.countDown();
      executor.shutdownNow();
      assertTrue(executor.awaitTermination(3, TimeUnit.SECONDS));
    }
  }

  @Test
  void defaultAbnormalDetachIsNotToleratedByAudioStop() throws Exception {
    for (boolean asr : new boolean[] {true, false}) {
      Peer peer = upgrade();
      Probe probe = new Probe();
      CountDownLatch entered = new CountDownLatch(1);
      CountDownLatch release = new CountDownLatch(1);
      probe.dataAction =
          () -> {
            entered.countDown();
            await(release);
          };
      try (Session session = session(asr, RequestOptions.NONE)) {
        session.listen(probe);
        session.start();
        assertEquals("connected", probe.next());
        peer.data(session);
        try {
          assertTrue(entered.await(3, TimeUnit.SECONDS));
          TaskChannel handle = session.channel();
          handle.close();
          assertTrue(peer.closed.await(3, TimeUnit.SECONDS));
          assertFalse(handle.isTerminalReceived());
          RuntimeException failure = assertThrows(RuntimeException.class, session::stop);
          assertSame(failure, assertThrows(RuntimeException.class, session::stop));
          assertNull(session.channel(), "failed callback retained its lease");
        } finally {
          release.countDown();
        }
        assertTrue(session.await(WAIT));
        assertEquals("sdk.ws.IllegalState", ((SdkException) probe.failure).getCode());
        assertEquals(Arrays.asList(asr ? "data" : "audio:[9]", "error"), probe.drain());
        assertEquals(1, probe.terminals.get());
      }
    }
  }

  @Test
  void defaultUpstreamSendFailureIsNotToleratedByAudioStopOrCancel() throws Exception {
    for (boolean asr : new boolean[] {true, false}) {
      for (int operation = 0; operation < (asr ? 1 : 2); operation++) {
        Peer peer = upgrade();
        Probe probe = new Probe();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        probe.dataAction =
            () -> {
              entered.countDown();
              await(release);
            };
        try (Session session = session(asr, RequestOptions.NONE)) {
          session.listen(probe);
          session.start();
          assertEquals("connected", probe.next());
          peer.data(session);
          RuntimeException failure;
          try {
            assertTrue(entered.await(3, TimeUnit.SECONDS));
            rejectSends(session.channel());
            final int op = operation;
            failure =
                assertThrows(
                    RuntimeException.class,
                    () -> {
                      if (op == 1) session.tts.cancel(WAIT);
                      else session.stop();
                    });
            assertEquals("sdk.ws.UpstreamQueueFull", ((SdkException) failure).getCode());
          } finally {
            release.countDown();
          }
          assertTrue(session.await(WAIT));
          assertSame(failure, probe.failure);
          assertEquals(Arrays.asList(asr ? "data" : "audio:[9]", "error"), probe.drain());
          assertEquals(1, probe.terminals.get());
        }
      }
    }
  }

  @Test
  void asrLateAudioDoesNotReplaceReceivedTaskTerminal() throws Exception {
    assertLateSendPreservesTaskTerminal(true, 0);
  }

  @Test
  void asrLateContextDoesNotReplaceReceivedTaskTerminal() throws Exception {
    assertLateSendPreservesTaskTerminal(true, 1);
  }

  @Test
  void ttsLateTextDoesNotReplaceReceivedTaskTerminal() throws Exception {
    assertLateSendPreservesTaskTerminal(false, 0);
  }

  @Test
  void ttsLateFlushDoesNotReplaceReceivedTaskTerminal() throws Exception {
    assertLateSendPreservesTaskTerminal(false, 1);
  }

  private enum LateSendPeer {
    QUEUED_TERMINAL,
    PEER_CLOSED,
    PEER_OPEN
  }

  private void assertLateSendPreservesTaskTerminal(boolean asr, int operation) throws Exception {
    for (LateSendPeer mode : LateSendPeer.values()) {
      boolean queuedTerminal = mode == LateSendPeer.QUEUED_TERMINAL;
      for (boolean failed : new boolean[] {false, true}) {
        Peer peer = upgrade();
        Probe probe = new Probe();
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        String data = asr ? "data" : "audio:[9]";
        try (Session session = session(asr, RequestOptions.NONE)) {
          probe.dataAction =
              () -> {
                entered.countDown();
                await(release);
              };
          session.listen(probe);
          session.start();
          assertEquals("connected", probe.next());
          TaskChannel ch = session.channel();
          peer.data(session);
          try {
            assertTrue(entered.await(3, TimeUnit.SECONDS));
            peer.data(session);
            if (!asr)
              peer.send(session.id(), "result-generated", "{\"output\":{\"text\":\"pending\"}}");
            if (failed) peer.fail(session.id());
            else peer.send(session.id(), "task-finished", "{\"output\":{}}");
            if (queuedTerminal) {
              // The real transport queue is the receipt barrier; never add a second audio task.
              awaitQueuedTerminal(ch, failed ? "task-failed" : "task-finished");
            } else if (mode == LateSendPeer.PEER_CLOSED) {
              // notifyPeerClose runs on the reader thread and may precede demux routing of the
              // terminal, so the receipt barrier must be established before the peer closes.
              awaitQueuedTerminal(ch, failed ? "task-failed" : "task-finished");
              assertTrue(peer.socket.close(1000, "terminal then close"));
              assertTrue(peer.closed.await(3, TimeUnit.SECONDS));
              java.util.concurrent.atomic.AtomicBoolean peerClosed =
                  (java.util.concurrent.atomic.AtomicBoolean) field(ch, "peerClosed");
              awaitCondition(peerClosed::get, "default transport did not observe its close");
            } else {
              awaitQueuedTerminal(ch, failed ? "task-failed" : "task-finished");
            }
            assertTrue(ch.isTerminalReceived());
            assertFalse((Boolean) field(session.real(), "terminal"));
            if (failed) {
              // A received task-failed owns the outcome: the caller gets its mapped business
              // error, never a generic send failure that would mask it.
              DashScopeException business =
                  assertThrows(
                      DashScopeException.class,
                      () -> session.send(operation),
                      mode + " task-failed");
              assertEquals("DecodingError", business.getCode());
            } else {
              assertEquals(
                  "sdk.ws.IllegalState",
                  assertThrows(
                          SdkException.class,
                          () -> session.send(operation),
                          mode + " task-finished")
                      .getCode());
            }
          } finally {
            release.countDown();
          }
          assertTrue(session.await(WAIT));
          List<String> expected = new java.util.ArrayList<>(Arrays.asList(data, data));
          if (!asr) expected.add("result-generated");
          if (failed) {
            assertInstanceOf(DashScopeException.class, probe.failure);
            assertEquals("DecodingError", ((DashScopeException) probe.failure).getCode());
            assertTrue(probe.failure.getMessage().contains("decode failed"));
            expected.add("error");
          } else {
            assertNull(probe.failure, "late rejection replaced received success");
            if (!asr) expected.add("task-finished");
            expected.add("complete");
          }
          assertEquals(expected, probe.drain());
          assertEquals(1, probe.terminals.get());
          if (mode == LateSendPeer.PEER_OPEN) assertNoLateWrites(peer);
        }
      }
    }
  }

  private static void awaitQueuedTerminal(TaskChannel channel, String terminalEvent)
      throws Exception {
    Collection<?> inbox = (Collection<?>) field(channel, "inbox");
    awaitCondition(
        () -> inbox.stream().anyMatch(item -> terminalEvent.equals(((TaskEvent) item).getEvent())),
        "terminal was not queued");
    assertFalse(((java.util.concurrent.atomic.AtomicBoolean) field(channel, "peerClosed")).get());
  }

  private void assertNoLateWrites(Peer peer) throws Exception {
    // This fixture disables idle retention, so release queues close after application writes.
    assertTrue(peer.closed.await(3, TimeUnit.SECONDS));
    assertEquals(0, peer.writesAfterRun.get(), "late write reached the peer");
  }

  @Test
  void asrAwaitIncludesExplicitCloseOfOwnedChannel() throws Exception {
    assertAwaitIncludesBlockedChannelClose(true);
  }

  @Test
  void ttsAwaitIncludesExplicitCloseOfOwnedChannel() throws Exception {
    assertAwaitIncludesBlockedChannelClose(false);
  }

  private void assertAwaitIncludesBlockedChannelClose(boolean asr) throws Exception {
    for (boolean ack : new boolean[] {false, true}) {
      Peer peer = upgrade();
      peer.ackRun = ack;
      Probe probe = new Probe();
      CountDownLatch connected = new CountDownLatch(1), release = new CountDownLatch(1);
      probe.connectedAction =
          () -> {
            connected.countDown();
            await(release);
          };
      ExecutorService executor = Executors.newFixedThreadPool(3);
      try (Session session = session(asr, RequestOptions.NONE)) {
        session.listen(probe);
        Future<?> starting = executor.submit(session::start);
        try {
          assertTrue(peer.runReceived.await(3, TimeUnit.SECONDS));
          if (ack) {
            starting.get(3, TimeUnit.SECONDS);
            assertTrue(connected.await(3, TimeUnit.SECONDS));
          }
          java.util.concurrent.atomic.AtomicBoolean detached =
              (java.util.concurrent.atomic.AtomicBoolean) field(session.channel(), "detached");
          Future<?> closing;
          // The real handle owns a binary lane. Gate physical transport teardown after detach.
          synchronized (field(AudioTestChannels.physical(session.channel()), "rawQueueLock")) {
            closing = executor.submit(session::close);
            awaitCondition(detached::get, "close did not reach the real channel");
            if (ack) {
              Thread worker = probe.threads.iterator().next();
              release.countDown();
              worker.join(1_000);
              assertFalse(worker.isAlive(), "canceled listener did not exit");
            }
            executor.submit(session::close).get(1, TimeUnit.SECONDS);
            assertFalse(closing.isDone(), "second close finished the first close's cleanup");
            assertFalse(session.await(Duration.ZERO), "await skipped owned channel cleanup");
            assertFalse(
                session.await(Duration.ofMillis(20)), "await skipped owned channel cleanup");
          }
          closing.get(3, TimeUnit.SECONDS);
          if (!ack)
            assertThrows(
                java.util.concurrent.ExecutionException.class,
                () -> starting.get(3, TimeUnit.SECONDS));
          assertTrue(session.await(WAIT));
          assertTrue(peer.closed.await(3, TimeUnit.SECONDS));
          assertEquals(0, probe.terminals.get());
          assertEquals(
              ack ? Collections.singletonList("connected") : Collections.emptyList(),
              probe.drain());
        } finally {
          release.countDown();
        }
      } finally {
        executor.shutdownNow();
        assertTrue(executor.awaitTermination(3, TimeUnit.SECONDS));
      }
    }
  }

  @Test
  void asrStopStagesLongResultBurstAndReleasesItInFifoOrder() throws Exception {
    Peer peer = upgrade();
    Probe probe = new Probe();
    CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
    probe.dataAction =
        () -> {
          entered.countDown();
          await(release);
        };
    try (Session session = session(true, RequestOptions.NONE)) {
      session.listen(probe);
      session.start();
      assertEquals("connected", probe.next());
      peer.data(session);
      try {
        assertTrue(entered.await(3, TimeUnit.SECONDS));
        for (int i = 0; i < 1024; i++) peer.result(session.id(), "burst-" + i);
        session.stop();
        assertFalse(session.await(Duration.ZERO));
        assertEquals(1025, session.buffer().size(), "stop must stage results and task-finished");
      } finally {
        release.countDown();
      }
      assertTrue(session.await(WAIT));
      assertNull(probe.failure);
      List<String> expected = new java.util.ArrayList<>();
      expected.add("data");
      for (int i = 0; i < 1024; i++) expected.add("burst-" + i);
      expected.add("complete");
      assertEquals(expected, probe.drain());
      assertTrue(session.buffer().isEmpty());
    }
  }

  private static void awaitCondition(java.util.function.BooleanSupplier condition, String message) {
    long deadline = System.nanoTime() + WAIT.toNanos();
    while (!condition.getAsBoolean() && System.nanoTime() < deadline) Thread.yield();
    assertTrue(condition.getAsBoolean(), message);
  }

  private Session session(boolean asr, RequestOptions options) {
    return new Session(
        asr
            ? client
                .audio()
                .asr()
                .createSession(
                    AsrSessionParams.builder()
                        .model("paraformer-realtime-v2")
                        .format("pcm")
                        .sampleRate(16000)
                        .build(),
                    options)
            : null,
        asr
            ? null
            : client
                .audio()
                .tts()
                .createSession(
                    TtsSessionParams.builder().model("cosyvoice-v2").voice("longxiaochun").build(),
                    options));
  }

  private Peer upgrade() {
    Peer peer = new Peer();
    server.enqueue(new MockResponse().withWebSocketUpgrade(peer));
    return peer;
  }

  private static void await(CountDownLatch latch) {
    try {
      assertTrue(latch.await(5, TimeUnit.SECONDS), "test latch timed out");
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new AssertionError(e);
    }
  }

  private static Object field(Object target, String name) throws Exception {
    if (target instanceof TaskChannel
        && target.getClass().getEnclosingClass()
            == com.alibaba.dashscope.transport.ws.WsConnectionPool.class) {
      // Keep receive/close barriers on the real leased handle and physical socket.
      if ("inbox".equals(name) || "detached".equals(name)) {
        target = field(target, "handle");
      } else if ("peerClosed".equals(name)) {
        target = field(target, "connection");
        name = "peerCloseNotified";
      } else if ("socket".equals(name)) {
        target = field(target, "connection");
      }
    }
    Field field = target.getClass().getDeclaredField(name);
    field.setAccessible(true);
    return field.get(target);
  }

  private static void rejectSends(Object channel) throws Exception {
    if (channel instanceof TaskChannel
        && channel.getClass().getEnclosingClass()
            == com.alibaba.dashscope.transport.ws.WsConnectionPool.class) {
      channel = field(channel, "connection");
    }
    Field socketField = channel.getClass().getDeclaredField("socket");
    socketField.setAccessible(true);
    WebSocket original = (WebSocket) socketField.get(channel);
    socketField.set(
        channel,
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
    final RecognitionSession asr;
    final SynthesisSession tts;

    Session(RecognitionSession asr, SynthesisSession tts) {
      this.asr = asr;
      this.tts = tts;
    }

    void listen(Probe probe) {
      if (asr != null) {
        asr.setListener(probe);
      } else {
        tts.setListener(probe);
      }
    }

    void start() {
      if (asr != null) {
        asr.start();
      } else {
        tts.start();
      }
    }

    void stop() {
      stop(WAIT);
    }

    void stop(Duration timeout) {
      if (asr != null) {
        asr.stop(timeout);
      } else {
        tts.stop(timeout);
      }
    }

    String id() {
      return asr != null ? asr.getTaskId() : tts.getTaskId();
    }

    boolean await(Duration timeout) {
      return asr != null ? asr.awaitCompletion(timeout) : tts.awaitCompletion(timeout);
    }

    Iterable<?> pull(boolean raw) {
      if (asr != null) {
        return raw ? asr.events() : asr.results();
      }
      return raw ? tts.events() : tts.audioChunks();
    }

    Object real() {
      return asr != null ? asr : tts;
    }

    TaskChannel channel() throws Exception {
      return (TaskChannel) field(real(), "channel");
    }

    Collection<?> buffer() throws Exception {
      return (Collection<?>) field(real(), asr != null ? "listenerPending" : "delivered");
    }

    void send(int op) {
      if (asr != null) {
        if (op == 0) {
          asr.sendAudioFrame(new byte[] {1});
        } else if (op == 1) {
          asr.updateContext(Collections.emptyMap());
        } else {
          asr.stop();
        }
      } else {
        if (op == 0) {
          tts.sendText("text");
        } else if (op == 1) {
          tts.flush();
        } else if (op == 2) {
          tts.stop();
        } else {
          tts.cancel();
        }
      }
    }

    @Override
    public void close() {
      if (asr != null) {
        asr.close();
      } else {
        tts.close();
      }
    }
  }

  private static final class Probe implements RecognitionListener, SynthesisListener {
    final BlockingQueue<String> calls = new LinkedBlockingQueue<>();
    final java.util.Set<Thread> threads = java.util.concurrent.ConcurrentHashMap.newKeySet();
    final AtomicInteger terminals = new AtomicInteger();
    volatile WsConnectionInfo info;
    volatile AsrResult result;
    volatile Throwable failure;
    volatile Runnable connectedAction = () -> {};
    volatile Runnable dataAction = () -> {};
    volatile Runnable eventAction = () -> {};
    volatile Runnable completeAction = () -> {};
    volatile Runnable errorAction = () -> {};

    private void record(String value) {
      threads.add(Thread.currentThread());
      calls.add(value);
    }

    @Override
    public void onConnected(WsConnectionInfo value) {
      info = value;
      record("connected");
      connectedAction.run();
    }

    @Override
    public void onResult(AsrResult value) {
      result = value;
      record(value.getSentence().getText());
      dataAction.run();
    }

    @Override
    public void onAudio(byte[] value) {
      record("audio:" + Arrays.toString(value));
      dataAction.run();
    }

    @Override
    public void onEvent(JsonNode value) {
      record(value.path("header").path("event").asText());
      eventAction.run();
    }

    @Override
    public void onComplete() {
      terminals.incrementAndGet();
      record("complete");
      completeAction.run();
    }

    @Override
    public void onError(Throwable value) {
      failure = value;
      terminals.incrementAndGet();
      record("error");
      errorAction.run();
    }

    String next() throws Exception {
      String value = calls.poll(3, TimeUnit.SECONDS);
      assertNotNull(value, "listener failed to deliver incrementally");
      return value;
    }

    List<String> drain() {
      List<String> out = new java.util.ArrayList<>();
      calls.drainTo(out);
      return out;
    }
  }

  private static final class Peer extends WebSocketListener {
    final CountDownLatch closed = new CountDownLatch(1);
    final CountDownLatch runReceived = new CountDownLatch(1);
    final BlockingQueue<JsonNode> finishes = new LinkedBlockingQueue<>();
    final AtomicInteger writesAfterRun = new AtomicInteger();
    volatile WebSocket socket;
    volatile boolean finish = true;
    volatile boolean failRun;
    volatile boolean ackRun = true;

    @Override
    public void onOpen(WebSocket socket, Response response) {
      this.socket = socket;
    }

    @Override
    public void onMessage(WebSocket socket, String text) {
      JsonNode frame = JsonSupport.readTree(text);
      String action = frame.path("header").path("action").asText();
      String id = frame.path("header").path("task_id").asText();
      if ("run-task".equals(action)) {
        if (failRun) fail(id);
        else if (ackRun) send(id, "task-started", "{}");
        runReceived.countDown();
      } else {
        writesAfterRun.incrementAndGet();
      }
      if ("finish-task".equals(action)) {
        finishes.add(frame);
        if (finish) send(id, "task-finished", "{\"output\":{},\"usage\":{\"total_tokens\":3}}");
      }
    }

    @Override
    public void onMessage(WebSocket socket, ByteString bytes) {
      writesAfterRun.incrementAndGet();
    }

    void data(Session session) {
      if (session.asr != null) result(session.id(), "data");
      else socket.send(ByteString.of((byte) 9));
    }

    void result(String id, String text) {
      send(
          id,
          "result-generated",
          "{\"output\":{\"sentence\":{\"text\":\""
              + text
              + "\",\"sentence_end\":true}},\"usage\":{\"total_tokens\":7}}");
    }

    void send(String id, String event, String payload) {
      assertTrue(
          socket.send(
              "{\"header\":{\"task_id\":\""
                  + id
                  + "\",\"event\":\""
                  + event
                  + "\"},\"payload\":"
                  + payload
                  + "}"));
    }

    void fail(String id) {
      socket.send(
          "{\"header\":{\"task_id\":\""
              + id
              + "\",\"event\":\"task-failed\",\"error_code\":\"DecodingError\",\"error_message\":\"decode"
              + " failed\"},\"payload\":{}}");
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
