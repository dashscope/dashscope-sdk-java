// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.errors.ApiStatusException;
import com.alibaba.dashscope.errors.SdkException;
import com.alibaba.dashscope.resources.tingwu.TingWuRealtimeListener;
import com.alibaba.dashscope.resources.tingwu.TingWuRealtimeSession;
import com.alibaba.dashscope.transport.ws.TaskChannel;
import com.alibaba.dashscope.transport.ws.WsConnection;
import com.alibaba.dashscope.transport.ws.WsConnectionInfo;
import com.alibaba.dashscope.types.tingwu.TingWuRealtimeParams;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.reflect.Field;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Predicate;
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
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
// Scripted upgrades each own an endpoint; prevent later runs from reaching an earlier peer.
@SetEnvironmentVariable(key = "DASHSCOPE_HTTP_MAX_KEEPALIVE_CONNECTIONS", value = "0")
class TingWuRealtimeListenerTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final Duration WAIT = Duration.ofSeconds(5);
  private static final TingWuRealtimeParams PARAMS =
      TingWuRealtimeParams.builder().model("tingwu-turbo").appId("app-1").build();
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
            .timeout(WAIT)
            .maxRetries(0)
            .build();
  }

  @AfterEach
  void tearDown() throws IOException {
    client.close();
    server.shutdown();
  }

  @Test
  void connectedAndOrderedRawResultsArriveOnOneWorkerAndCallbackCanStop() throws Exception {
    Endpoint endpoint = upgrade();
    BlockingQueue<WsConnectionInfo> lifecycle = new LinkedBlockingQueue<>();
    RequestOptions options = RequestOptions.builder().onConnected(lifecycle::add).build();
    try (TingWuRealtimeSession session = client.tingwu().realtime(PARAMS, options)) {
      Recorder listener =
          new Recorder() {
            @Override
            public void onEvent(JsonNode event) {
              super.onEvent(event);
              assertFalse(Thread.holdsLock(session));
              if ("transcription".equals(event.at("/payload/output/action").asText())) {
                assertThrows(
                    IllegalStateException.class, () -> session.awaitCompletion(Duration.ZERO));
                session.stop();
              }
            }
          };
      session.setListener(listener);
      session.start();
      String task = endpoint.runTask();
      endpoint.result(task, "transcription");
      JsonNode finish = endpoint.nextCommand("finish-task");
      assertEquals(task, finish.at("/header/task_id").asText());
      assertEquals("duplex", finish.at("/header/streaming").asText());
      assertEquals("app-1", finish.at("/payload/input/appId").asText());
      assertEquals("stop", finish.at("/payload/input/directive").asText());
      assertFalse(session.awaitCompletion(Duration.ofMillis(20)));
      endpoint.result(task, "speech-end");
      assertTrue(session.awaitCompletion(WAIT));
      assertEquals(
          Arrays.asList("connected", "transcription", "speech-end", "complete"), listener.calls);
      assertEquals(task, listener.frames.get(0).at("/header/task_id").asText());
      assertSame(lifecycle.poll(5, TimeUnit.SECONDS), listener.connections.get(0));
      assertEquals("upgrade-id", listener.connections.get(0).getRequestId());
      Thread worker = listener.threads.get(0);
      assertNotSame(Thread.currentThread(), worker);
      assertNotSame(endpoint.ioThread, worker);
      assertTrue(worker.isDaemon());
      assertFalse(worker.getName().contains("OkHttp"));
      assertTrue(listener.threads.stream().allMatch(thread -> thread == worker));
    }
  }

  @Test
  void registrationAndPullAccessorExcludeEachOtherBeforeStartAndAfterClose() {
    try (TingWuRealtimeSession pull = client.tingwu().realtime(PARAMS);
        TingWuRealtimeSession push = client.tingwu().realtime(PARAMS)) {
      pull.events();
      pull.events();
      assertThrows(SdkException.class, () -> pull.setListener(frame -> {}));
      push.setListener(frame -> {});
      assertThrows(SdkException.class, push::events);
      push.close();
      assertThrows(SdkException.class, push::events);
    }
    upgrade();
    try (TingWuRealtimeSession session = client.tingwu().realtime(PARAMS)) {
      session.start();
      assertThrows(SdkException.class, () -> session.setListener(frame -> {}));
      session.close();
      assertThrows(SdkException.class, () -> session.setListener(frame -> {}));
    }
  }

  @Test
  void closeAfterRegistrationCancelsPendingDeliveryAndFirstStartUsesFreshDelivery()
      throws Exception {
    Endpoint endpoint = upgrade();
    try (TingWuRealtimeSession session = client.tingwu().realtime(PARAMS)) {
      Recorder listener = new Recorder();
      session.setListener(listener);
      assertFalse(session.awaitCompletion(Duration.ZERO));
      session.close();
      session.close();
      assertTrue(session.awaitCompletion(Duration.ZERO));
      assertTrue(listener.calls.isEmpty());
      assertEquals(0, server.getRequestCount());

      session.start();
      endpoint.send(endpoint.runTask(), "task-finished", null, false);
      assertTrue(session.awaitCompletion(WAIT));
      assertEquals(Arrays.asList("connected", "task-finished", "complete"), listener.calls);
      assertTrue(listener.errors.isEmpty());
    }
  }

  @Test
  void callbackCloseCancelsWithoutSuccessAndSameListenerCanRunAgain() throws Exception {
    Endpoint first = upgrade();
    Endpoint second = upgrade();
    CountDownLatch callbackClosed = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    try (TingWuRealtimeSession session = client.tingwu().realtime(PARAMS)) {
      Recorder listener =
          new Recorder() {
            @Override
            public void onEvent(JsonNode event) {
              super.onEvent(event);
              if ("transcription".equals(event.at("/payload/output/action").asText())) {
                session.close();
                callbackClosed.countDown();
                await(release);
              }
            }
          };
      session.setListener(listener);
      try {
        session.start();
        first.result(first.runTask(), "transcription");
        await(callbackClosed);
        assertFalse(session.awaitCompletion(Duration.ofMillis(20)));
        assertThrows(SdkException.class, session::start);
        assertThrows(SdkException.class, () -> session.setListener(frame -> {}));
      } finally {
        release.countDown();
      }
      assertTrue(session.awaitCompletion(WAIT));
      assertEquals(Arrays.asList("connected", "transcription"), listener.calls);
      session.start();
      second.send(second.runTask(), "task-finished", null, false);
      assertTrue(session.awaitCompletion(WAIT));
      assertEquals(
          Arrays.asList("connected", "transcription", "connected", "task-finished", "complete"),
          listener.calls);
    }
  }

  @Test
  void explicitCloseWakesTheReceiverWithoutSuccessfulCompletion() throws Exception {
    Endpoint endpoint = upgrade();
    CountDownLatch connected = new CountDownLatch(1);
    try (TingWuRealtimeSession session = client.tingwu().realtime(PARAMS)) {
      Recorder listener =
          new Recorder() {
            @Override
            public void onConnected(WsConnectionInfo info) {
              super.onConnected(info);
              connected.countDown();
            }
          };
      session.setListener(listener);
      session.start();
      endpoint.runTask();
      await(connected);
      session.close();
      assertTrue(session.awaitCompletion(WAIT));
      assertEquals(Collections.singletonList("connected"), listener.calls);
    }
  }

  @Test
  void awaitIncludesExternalCloseAfterAckBeforeWorkerLaunch() throws Exception {
    Endpoint endpoint = upgrade(false, false);
    try (TingWuRealtimeSession session = client.tingwu().realtime(PARAMS)) {
      Recorder listener = new Recorder();
      session.setListener(listener);
      FutureTask<Void> startup = new FutureTask<>(session::start, null);
      Thread starter = startThread(startup);
      String task = endpoint.runTask();
      WsConnection physical = AudioTestChannels.physical(session);
      Object callbacks = connectionField(physical, "callbacks");
      synchronized (callbacks) {
        endpoint.send(task, "task-started", null, false);
        // Snapshot lookup happens after ACK processing but before delivery.start().
        awaitThread(starter, info -> blockedOn(info, callbacks));
        assertAwaitIncludesCloseCleanup(session, physical, () -> {});
      }
      startup.get(5, TimeUnit.SECONDS);
      assertTrue(session.awaitCompletion(WAIT));
      assertTrue(listener.calls.isEmpty());
    }
  }

  @Test
  void awaitIncludesExternalCloseAfterActiveWorkerExits() throws Exception {
    Endpoint endpoint = upgrade();
    Gate listener = new Gate();
    try (TingWuRealtimeSession session = client.tingwu().realtime(PARAMS)) {
      session.setListener(listener);
      session.start();
      endpoint.runTask();
      try {
        await(listener.entered);
        Thread worker = listener.threads.get(0);
        assertAwaitIncludesCloseCleanup(
            session,
            AudioTestChannels.physical(session),
            () -> {
              listener.release.countDown();
              worker.join(WAIT.toMillis());
              assertFalse(worker.isAlive(), "worker should exit while external close is blocked");
            });
      } finally {
        listener.release.countDown();
      }
      assertEquals(Collections.singletonList("connected"), listener.calls);
    }
  }

  private static void assertAwaitIncludesCloseCleanup(
      TingWuRealtimeSession session, WsConnection physical, Interruptible beforeAwait)
      throws Exception {
    // Force a real binary-owner teardown to wait before closing the physical transport.
    Object rawQueueLock = connectionField(physical, "rawQueueLock");
    FutureTask<Void> close = new FutureTask<>(session::close, null);
    FutureTask<Void> secondClose = new FutureTask<>(session::close, null);
    synchronized (rawQueueLock) {
      Thread closer = startThread(close);
      awaitThread(closer, info -> blockedOn(info, rawQueueLock));
      beforeAwait.run();
      Thread second = startThread(secondClose);
      awaitThread(
          second,
          info ->
              secondClose.isDone()
                  || (info != null && info.getThreadState() == Thread.State.BLOCKED));
      FutureTask<Boolean> waiting =
          new FutureTask<>(() -> session.awaitCompletion(Duration.ofMillis(20)));
      startThread(waiting);
      assertFalse(waiting.get(2, TimeUnit.SECONDS), "channel cleanup is still blocked");
    }
    close.get(5, TimeUnit.SECONDS);
    secondClose.get(5, TimeUnit.SECONDS);
    assertTrue(session.awaitCompletion(WAIT));
  }

  @Test
  void stopReturnsWithoutSendingFinishWhileStartupAckIsWithheld() throws Exception {
    Endpoint endpoint = upgrade(false, false);
    ExecutorService executor = Executors.newFixedThreadPool(2);
    try (TingWuRealtimeSession session = client.tingwu().realtime(PARAMS)) {
      Future<?> startup = executor.submit(session::start);
      try {
        String task = endpoint.runTask();
        CountDownLatch stopReturned = new CountDownLatch(1);
        try {
          executor.submit(
              () -> {
                session.stop();
                stopReturned.countDown();
              });
          assertTrue(stopReturned.await(2, TimeUnit.SECONDS), "stop waited for task-started");
          assertNull(endpoint.commands.poll(100, TimeUnit.MILLISECONDS), "sent finish before ACK");
        } finally {
          endpoint.send(task, "task-started", null, false);
        }
        startup.get(5, TimeUnit.SECONDS);
        session.stop();
        assertEquals(task, endpoint.nextCommand("finish-task").at("/header/task_id").asText());
      } finally {
        startup.cancel(true);
      }
    } finally {
      executor.shutdownNow();
    }
  }

  @Test
  void awaitTimesOutWhileStartStillWaitsForTaskStarted() throws Exception {
    Endpoint endpoint = upgrade(false, false);
    ExecutorService executor = Executors.newFixedThreadPool(2);
    try (TingWuRealtimeSession session = client.tingwu().realtime(PARAMS)) {
      Recorder listener = new Recorder();
      session.setListener(listener);
      Future<?> startup = executor.submit(session::start);
      try {
        String task = endpoint.runTask();
        Future<Boolean> waiting =
            executor.submit(() -> session.awaitCompletion(Duration.ofMillis(20)));
        assertFalse(waiting.get(2, TimeUnit.SECONDS));
        endpoint.send(task, "task-started", null, false);
        startup.get(5, TimeUnit.SECONDS);
        endpoint.send(task, "task-finished", null, false);
        assertTrue(session.awaitCompletion(WAIT));
        assertEquals(Arrays.asList("connected", "task-finished", "complete"), listener.calls);
      } finally {
        startup.cancel(true);
      }
    } finally {
      executor.shutdownNow();
    }
  }

  @Test
  @SetEnvironmentVariable(key = "DASHSCOPE_HTTP_MAX_KEEPALIVE_CONNECTIONS", value = "20")
  void startupAckTimeoutUsesRequestOptionsAndReportsSameFailure() throws Exception {
    for (boolean reuse : new boolean[] {false, true}) {
      Endpoint endpoint = reuse ? upgrade() : upgrade(false, false);
      if (reuse) {
        Endpoint warm = endpoint;
        try (TingWuRealtimeSession prior = client.tingwu().realtime(PARAMS)) {
          prior.start();
          warm.send(warm.runTask(), "task-finished", null, false);
          Iterator<JsonNode> frames = prior.events().iterator();
          assertEquals("task-finished", frames.next().at("/header/event").asText());
          assertFalse(frames.hasNext());
          // Keep the warmed socket but withhold the next task ACK.
          warm.acknowledgeStart = false;
        }
      }
      Recorder listener = new Recorder();
      RequestOptions options = RequestOptions.builder().timeout(Duration.ofMillis(300)).build();
      try (TingWuRealtimeSession session = client.tingwu().realtime(PARAMS, options)) {
        session.setListener(listener);
        CountDownLatch returned = new CountDownLatch(1);
        FutureTask<RuntimeException> startup =
            new FutureTask<>(
                () -> {
                  try {
                    session.start();
                    return null;
                  } catch (RuntimeException failure) {
                    return failure;
                  } finally {
                    returned.countDown();
                  }
                });
        startThread(startup);
        String task = endpoint.runTask();
        try {
          assertTrue(returned.await(2, TimeUnit.SECONDS), "start ignored the ACK timeout");
          RuntimeException failure = startup.get(2, TimeUnit.SECONDS);
          assertInstanceOf(com.alibaba.dashscope.errors.ApiTimeoutException.class, failure);
          assertTrue(session.awaitCompletion(WAIT));
          assertEquals(Collections.singletonList("error"), listener.calls);
          assertSame(failure, listener.errors.get(0));
        } finally {
          if (returned.getCount() != 0) {
            endpoint.send(task, "task-started", null, false);
          }
          startup.get(5, TimeUnit.SECONDS);
        }
      }
    }
  }

  @Test
  @SetEnvironmentVariable(key = "DASHSCOPE_HTTP_MAX_KEEPALIVE_CONNECTIONS", value = "20")
  void closeCancelsStartupWhileTaskStartedIsWithheld() throws Exception {
    for (boolean reuse : new boolean[] {false, true}) {
      Endpoint endpoint = reuse ? upgrade() : upgrade(false, false);
      if (reuse) {
        Endpoint warm = endpoint;
        try (TingWuRealtimeSession prior = client.tingwu().realtime(PARAMS)) {
          prior.start();
          warm.send(warm.runTask(), "task-finished", null, false);
          Iterator<JsonNode> frames = prior.events().iterator();
          assertEquals("task-finished", frames.next().at("/header/event").asText());
          assertFalse(frames.hasNext());
          // Keep the warmed socket but withhold the next task ACK.
          warm.acknowledgeStart = false;
        }
      }
      Recorder listener = new Recorder();
      try (TingWuRealtimeSession session = client.tingwu().realtime(PARAMS)) {
        session.setListener(listener);
        FutureTask<RuntimeException> startup =
            new FutureTask<>(
                () -> {
                  try {
                    session.start();
                    return null;
                  } catch (RuntimeException failure) {
                    return failure;
                  }
                });
        startThread(startup);
        String task = endpoint.runTask();
        CountDownLatch closed = new CountDownLatch(1);
        FutureTask<Void> closing =
            new FutureTask<>(
                () -> {
                  session.close();
                  closed.countDown();
                  return null;
                });
        startThread(closing);
        try {
          assertTrue(closed.await(2, TimeUnit.SECONDS), "close was blocked by startup receive");
          assertInstanceOf(RuntimeException.class, startup.get(2, TimeUnit.SECONDS));
          assertTrue(session.awaitCompletion(WAIT));
          assertTrue(listener.calls.isEmpty(), "local cancellation notified success or error");
        } finally {
          if (closed.getCount() != 0) {
            endpoint.send(task, "task-started", null, false);
          }
          startup.get(5, TimeUnit.SECONDS);
          closing.get(5, TimeUnit.SECONDS);
        }
      }
    }
  }

  @Test
  void handshakeFailureThrowsAndReportsSameErrorWithoutConnected() {
    server.enqueue(new MockResponse().setResponseCode(403));
    try (TingWuRealtimeSession session = client.tingwu().realtime(PARAMS)) {
      Recorder listener = new Recorder();
      session.setListener(listener);
      ApiStatusException failure = assertThrows(ApiStatusException.class, session::start);
      assertTrue(session.awaitCompletion(WAIT));
      assertEquals(Collections.singletonList("error"), listener.calls);
      assertSame(failure, listener.errors.get(0));
      assertNotSame(Thread.currentThread(), listener.threads.get(0));
    }
  }

  @Test
  void startTaskRejectionReportsTheServerErrorAndPermitsRetry() {
    upgrade(true);
    Endpoint retry = upgrade();
    try (TingWuRealtimeSession session = client.tingwu().realtime(PARAMS)) {
      Recorder listener = new Recorder();
      session.setListener(listener);
      ApiStatusException failure = assertThrows(ApiStatusException.class, session::start);
      assertTrue(session.awaitCompletion(WAIT));
      assertEquals("TaskFailed", failure.getCode());
      assertEquals(Collections.singletonList("error"), listener.calls);
      assertSame(failure, listener.errors.get(0));
      session.start();
      retry.send(session.getTaskId(), "task-finished", null, false);
      assertTrue(session.awaitCompletion(WAIT));
      assertEquals(
          Arrays.asList("error", "connected", "task-finished", "complete"), listener.calls);
    }
  }

  @Test
  void payloadFailureUsesBusinessErrorAndIsNotDeliveredAsData() throws Exception {
    Endpoint endpoint = upgrade();
    try (TingWuRealtimeSession session = client.tingwu().realtime(PARAMS)) {
      Recorder listener = new Recorder();
      session.setListener(listener);
      session.start();
      endpoint.send(endpoint.runTask(), "result-generated", "task-failed", false);
      assertTrue(session.awaitCompletion(WAIT));
      assertEquals(Arrays.asList("connected", "error"), listener.calls);
      ApiStatusException failure = (ApiStatusException) listener.errors.get(0);
      assertEquals("TaskFailed", failure.getCode());
      assertEquals("payload failure", failure.getMessage());
      assertEquals("task-request", failure.getRequestId());
    }
  }

  @Test
  void malformedTransportFrameFailsTheReceiverExactlyOnce() throws Exception {
    Endpoint endpoint = upgrade();
    try (TingWuRealtimeSession session = client.tingwu().realtime(PARAMS)) {
      Recorder listener = new Recorder();
      session.setListener(listener);
      session.start();
      endpoint.runTask();
      assertTrue(endpoint.socket.send("{}"));
      assertTrue(session.awaitCompletion(WAIT));
      assertEquals(Arrays.asList("connected", "error"), listener.calls);
      assertTrue(listener.errors.get(0) instanceof SdkException);
    }
  }

  @Test
  void callbackFailureCleansUpBinaryOwnerBeforeReportingError() throws Exception {
    Endpoint endpoint = upgrade();
    try (TingWuRealtimeSession session = client.tingwu().realtime(PARAMS)) {
      IllegalArgumentException cause = new IllegalArgumentException("listener failure");
      Recorder listener =
          new Recorder() {
            @Override
            public void onEvent(JsonNode event) {
              throw cause;
            }

            @Override
            public void onError(Throwable error) {
              try {
                assertNull(
                    AudioTestChannels.channel(session), "callback failure retained its lease");
              } catch (Exception reflectionFailure) {
                throw new AssertionError(reflectionFailure);
              }
              super.onError(error);
            }
          };
      session.setListener(listener);
      session.start();
      endpoint.result(endpoint.runTask(), "transcription");
      assertTrue(session.awaitCompletion(WAIT));
      assertEquals(Arrays.asList("connected", "error"), listener.calls);
      assertSame(cause, listener.errors.get(0));
    }
  }

  @Test
  @SetEnvironmentVariable(key = "DASHSCOPE_HTTP_MAX_KEEPALIVE_CONNECTIONS", value = "20")
  void defaultListenerAndPullExhaustionReturnTheConsumedTaskLease() throws Exception {
    Endpoint endpoint = upgrade();
    WsConnectionInfo firstConnection = null;
    for (int round = 0; round < 3; round++) {
      Recorder listener = new Recorder();
      try (TingWuRealtimeSession session = client.tingwu().realtime(PARAMS)) {
        session.setListener(listener);
        session.start();
        String task = endpoint.runTask();
        endpoint.result(task, "transcription");
        endpoint.send(task, "task-finished", null, false);
        assertTrue(session.awaitCompletion(WAIT));
        assertEquals(
            Arrays.asList("connected", "transcription", "task-finished", "complete"),
            listener.calls);
        assertTrue(listener.errors.isEmpty());
        if (firstConnection == null) {
          firstConnection = listener.connections.get(0);
        } else {
          assertSame(firstConnection, listener.connections.get(0));
        }
      }
      try (TingWuRealtimeSession session = client.tingwu().realtime(PARAMS)) {
        session.start();
        String task = endpoint.runTask();
        endpoint.result(task, "transcription");
        endpoint.send(task, "task-finished", null, false);
        List<JsonNode> frames = new ArrayList<>();
        for (JsonNode frame : session.events()) {
          frames.add(frame);
        }
        assertEquals(2, frames.size());
        // No explicit close is needed before another session borrows the consumed lease.
        Recorder next = new Recorder();
        try (TingWuRealtimeSession borrower = client.tingwu().realtime(PARAMS)) {
          borrower.setListener(next);
          borrower.start();
          session.close();
          endpoint.send(endpoint.runTask(), "task-finished", null, false);
          assertTrue(borrower.awaitCompletion(WAIT));
          assertTrue(next.errors.isEmpty());
          assertSame(firstConnection, next.connections.get(0));
        }
      }
    }
    assertEquals(1, server.getRequestCount());
  }

  @Test
  @SetEnvironmentVariable(key = "DASHSCOPE_HTTP_MAX_KEEPALIVE_CONNECTIONS", value = "20")
  void defaultSpeechEndClosesInsteadOfReturningEvenWhenHeaderTerminalIsQueued() throws Exception {
    Endpoint endpoint = upgrade();
    Gate listener = new Gate();
    try (TingWuRealtimeSession session = client.tingwu().realtime(PARAMS)) {
      session.setListener(listener);
      session.start();
      String task = endpoint.runTask();
      try {
        await(listener.entered);
        Field channelField = TingWuRealtimeSession.class.getDeclaredField("channel");
        channelField.setAccessible(true);
        TaskChannel channel = (TaskChannel) channelField.get(session);
        endpoint.result(task, "speech-end");
        endpoint.send(task, "task-finished", null, false);
        awaitCondition(channel::isTerminalReceived);
      } finally {
        listener.release.countDown();
      }
      assertTrue(session.awaitCompletion(WAIT));
      assertEquals(Arrays.asList("connected", "speech-end", "complete"), listener.calls);
      Endpoint replacement = upgrade();
      Recorder next = new Recorder();
      try (TingWuRealtimeSession borrower = client.tingwu().realtime(PARAMS)) {
        borrower.setListener(next);
        borrower.start();
        session.forceClose();
        replacement.send(replacement.runTask(), "task-finished", null, false);
        assertTrue(borrower.awaitCompletion(WAIT));
        assertTrue(next.errors.isEmpty());
        assertNotSame(listener.connections.get(0), next.connections.get(0));
      }
      assertEquals(2, server.getRequestCount());
    }
  }

  @Test
  void forceCloseAbortsCurrentDefaultLeaseWithoutTerminalCallbacksAndAllowsRestart()
      throws Exception {
    Endpoint endpoint = upgrade();
    BlockingQueue<com.alibaba.dashscope.transport.ws.WsCloseInfo> closes =
        new LinkedBlockingQueue<>();
    DashScopeClient tracked =
        client.withOptions(ClientOptions.builder().onClose(closes::add).build());
    Gate listener = new Gate();
    try (TingWuRealtimeSession session = tracked.tingwu().realtime(PARAMS)) {
      session.setListener(listener);
      session.start();
      endpoint.runTask();
      try {
        await(listener.entered);
        session.forceClose();
        session.forceClose();
      } finally {
        listener.release.countDown();
      }
      assertTrue(session.awaitCompletion(WAIT));
      assertEquals(Collections.singletonList("connected"), listener.calls);
      com.alibaba.dashscope.transport.ws.WsCloseInfo closed = closes.poll(5, TimeUnit.SECONDS);
      assertNotNull(closed);
      assertSame(listener.connections.get(0), closed.getConnectionInfo());
      assertFalse(closed.isClean());
      assertNull(closed.getCode());
      assertNotNull(closed.getFailure());
      Endpoint replacement = upgrade();
      session.start();
      replacement.send(replacement.runTask(), "task-finished", null, false);
      assertTrue(session.awaitCompletion(WAIT));
      assertTrue(listener.errors.isEmpty());
      assertEquals(
          Arrays.asList("connected", "connected", "task-finished", "complete"), listener.calls);
      assertEquals(2, server.getRequestCount());
    }
  }

  @Test
  void speechEndClosesDefaultSocketAndRestartGetsFreshPhysicalConnection() throws Exception {
    Endpoint endpoint = upgrade();
    BlockingQueue<WsConnectionInfo> lifecycle = new LinkedBlockingQueue<>();
    RequestOptions options = RequestOptions.builder().onConnected(lifecycle::add).build();
    try (TingWuRealtimeSession session = client.tingwu().realtime(PARAMS, options)) {
      Recorder listener = new Recorder();
      session.setListener(listener);
      session.start();
      String first = endpoint.runTask();
      endpoint.result(first, "transcription");
      endpoint.result(first, "speech-end");
      assertTrue(session.awaitCompletion(WAIT));
      assertEquals(
          Arrays.asList("connected", "transcription", "speech-end", "complete"), listener.calls);
      assertTrue(endpoint.closed.await(5, TimeUnit.SECONDS), "speech-end alone must close socket");
      assertNull(AudioTestChannels.channel(session));
      Endpoint replacement = upgrade();
      session.close();
      session.start();
      String second = replacement.runTask();
      replacement.send(second, "task-finished", null, false);
      assertTrue(session.awaitCompletion(WAIT));
      assertEquals(
          Arrays.asList(
              "connected",
              "transcription",
              "speech-end",
              "complete",
              "connected",
              "task-finished",
              "complete"),
          listener.calls);
      assertTrue(listener.errors.isEmpty());
      assertSame(lifecycle.poll(5, TimeUnit.SECONDS), listener.connections.get(0));
      assertSame(lifecycle.poll(5, TimeUnit.SECONDS), listener.connections.get(1));
      assertNotSame(listener.connections.get(0), listener.connections.get(1));
      assertEquals(2, server.getRequestCount());
    }
  }

  @Test
  void stopDoesNotReplacePendingPeerClosedTaskFinished() throws Exception {
    pendingPeerClosedTerminal(false, TingWuRealtimeSession::stop);
  }

  @Test
  void stopDoesNotReplacePendingPeerClosedTaskFailed() throws Exception {
    pendingPeerClosedTerminal(true, TingWuRealtimeSession::stop);
  }

  @Test
  void rejectedAudioDoesNotReplacePendingPeerClosedTaskFinished() throws Exception {
    pendingPeerClosedTerminal(
        false,
        session -> assertThrows(SdkException.class, () -> session.sendAudioFrame(new byte[] {1})));
  }

  @Test
  void rejectedAudioDoesNotReplacePendingPeerClosedTaskFailed() throws Exception {
    pendingPeerClosedTerminal(
        true,
        session -> assertThrows(SdkException.class, () -> session.sendAudioFrame(new byte[] {1})));
  }

  private void pendingPeerClosedTerminal(boolean failed, Consumer<TingWuRealtimeSession> send)
      throws Exception {
    for (boolean closePeer : new boolean[] {false, true}) {
      Endpoint endpoint = upgrade();
      Gate listener = new Gate();
      try (TingWuRealtimeSession session = client.tingwu().realtime(PARAMS)) {
        session.setListener(listener);
        session.start();
        String task = endpoint.runTask();
        try {
          await(listener.entered);
          Field channelField = TingWuRealtimeSession.class.getDeclaredField("channel");
          channelField.setAccessible(true);
          TaskChannel channel = (TaskChannel) channelField.get(session);
          endpoint.send(task, failed ? "task-failed" : "task-finished", null, failed);
          awaitCondition(channel::isTerminalReceived);
          if (closePeer) {
            assertTrue(endpoint.socket.close(1000, "done"));
            Field connectionField = channel.getClass().getDeclaredField("connection");
            connectionField.setAccessible(true);
            WsConnection physical = (WsConnection) connectionField.get(channel);
            java.util.concurrent.atomic.AtomicBoolean peerClosed =
                (java.util.concurrent.atomic.AtomicBoolean)
                    connectionField(physical, "peerCloseNotified");
            awaitCondition(peerClosed::get);
          }
          send.accept(session);
          assertNull(endpoint.commands.poll(50, TimeUnit.MILLISECONDS), "late finish was sent");
        } finally {
          listener.release.countDown();
        }
        assertTrue(session.awaitCompletion(WAIT));
        if (failed) {
          assertEquals(Arrays.asList("connected", "error"), listener.calls);
          ApiStatusException error =
              assertInstanceOf(ApiStatusException.class, listener.errors.get(0));
          assertEquals("TaskFailed", error.getCode());
          assertEquals("header failure", error.getMessage());
          assertEquals("task-request", error.getRequestId());
        } else {
          assertEquals(Arrays.asList("connected", "task-finished", "complete"), listener.calls);
        }
      }
    }
  }

  private static void awaitCondition(java.util.function.BooleanSupplier condition)
      throws InterruptedException {
    long deadline = System.nanoTime() + WAIT.toNanos();
    while (!condition.getAsBoolean() && System.nanoTime() - deadline < 0) {
      TimeUnit.MILLISECONDS.sleep(1);
    }
    assertTrue(condition.getAsBoolean(), "transport did not reach the terminal barrier");
  }

  @Test
  void stopDoesNotReplacePendingDefaultTaskFinished() throws Exception {
    stopWhileTerminalPending(false);
  }

  @Test
  void stopDoesNotReplacePendingDefaultTaskFailed() throws Exception {
    stopWhileTerminalPending(true);
  }

  private void stopWhileTerminalPending(boolean failed) throws Exception {
    pendingDefaultTerminal(failed, TingWuRealtimeSession::stop);
  }

  private void pendingDefaultTerminal(boolean failed, Consumer<TingWuRealtimeSession> send)
      throws Exception {
    Endpoint endpoint = upgrade();
    Gate listener = new Gate();
    try (TingWuRealtimeSession session = client.tingwu().realtime(PARAMS)) {
      session.setListener(listener);
      session.start();
      String task = endpoint.runTask();
      try {
        await(listener.entered);
        endpoint.send(task, failed ? "task-failed" : "task-finished", null, failed);
        awaitCondition(AudioTestChannels.channel(session)::isTerminalReceived);
        send.accept(session);
      } finally {
        listener.release.countDown();
      }
      assertTrue(session.awaitCompletion(WAIT));
      if (failed) {
        assertEquals(Arrays.asList("connected", "error"), listener.calls);
        ApiStatusException error =
            assertInstanceOf(ApiStatusException.class, listener.errors.get(0));
        assertEquals("TaskFailed", error.getCode());
        assertEquals("header failure", error.getMessage());
        assertEquals("task-request", error.getRequestId());
      } else {
        assertEquals(Arrays.asList("connected", "task-finished", "complete"), listener.calls);
      }
    }
  }

  @Test
  void rejectedAudioDoesNotReplacePendingDefaultTaskFinished() throws Exception {
    audioWhileTerminalPending(false);
  }

  @Test
  void rejectedAudioDoesNotReplacePendingDefaultTaskFailed() throws Exception {
    audioWhileTerminalPending(true);
  }

  private void audioWhileTerminalPending(boolean failed) throws Exception {
    pendingDefaultTerminal(
        failed,
        session -> assertThrows(SdkException.class, () -> session.sendAudioFrame(new byte[] {1})));
  }

  @Test
  void defaultTaskQueueCapacityBoundsUnreadFrames() throws Exception {
    Endpoint endpoint = upgrade();
    Gate listener = new Gate();
    RequestOptions options = RequestOptions.builder().wsQueueCapacity(2).build();
    try (TingWuRealtimeSession session = client.tingwu().realtime(PARAMS, options)) {
      session.setListener(listener);
      session.start();
      String task = endpoint.runTask();
      try {
        await(listener.entered);
        Field channelField = TingWuRealtimeSession.class.getDeclaredField("channel");
        channelField.setAccessible(true);
        TaskChannel channel = (TaskChannel) channelField.get(session);
        BlockingQueue<?> inbox =
            (BlockingQueue<?>) AudioTestChannels.field(AudioTestChannels.handle(channel), "inbox");
        WsConnection physical = AudioTestChannels.physical(channel);
        Field failureField = WsConnection.class.getDeclaredField("terminalFailure");
        failureField.setAccessible(true);
        endpoint.result(task, "transcription");
        endpoint.result(task, "transcription");
        endpoint.result(task, "transcription");
        awaitCondition(
            () -> {
              try {
                return inbox.size() >= 3 || failureField.get(physical) != null;
              } catch (IllegalAccessException e) {
                throw new AssertionError(e);
              }
            });
      } finally {
        listener.release.countDown();
      }
      assertTrue(session.awaitCompletion(Duration.ofSeconds(1)), "overflow did not end delivery");
      assertEquals(Arrays.asList("connected", "error"), listener.calls);
      SdkException error = assertInstanceOf(SdkException.class, listener.errors.get(0));
      assertEquals("sdk.ws.QueueCapacityExceeded", error.getCode());
      assertNull(AudioTestChannels.channel(session), "overflow retained its lease");
    }
  }

  @Test
  void audioRejectionWithoutTaskTerminalStillFailsListener() throws Exception {
    sendWithoutTaskTerminal(session -> session.sendAudioFrame(new byte[] {1}));
  }

  @Test
  void pullThrowsOnFreshReadAfterExplicitCloseAndDoesNotReadRestartedTask() throws Exception {
    Endpoint first = upgrade();
    Endpoint second = upgrade();
    try (TingWuRealtimeSession session = client.tingwu().realtime(PARAMS)) {
      session.start();
      first.result(first.runTask(), "transcription");
      Iterator<JsonNode> old = session.events().iterator();
      assertEquals("transcription", old.next().at("/payload/output/action").asText());
      session.close();
      assertEquals("sdk.ws.IllegalState", assertThrows(SdkException.class, old::hasNext).getCode());

      session.start();
      String currentTask = second.runTask();
      second.send(currentTask, "task-finished", null, false);
      assertFalse(old.hasNext(), "old iterator must not consume the restarted task's frame");
      Iterator<JsonNode> current = session.events().iterator();
      assertEquals(currentTask, current.next().at("/header/task_id").asText());
      assertFalse(current.hasNext());
    }
  }

  @Test
  void unreadPullIteratorCannotAdoptRestartedTask() throws Exception {
    Endpoint first = upgrade();
    Endpoint second = upgrade();
    try (TingWuRealtimeSession session = client.tingwu().realtime(PARAMS)) {
      session.start();
      first.runTask();
      Iterator<JsonNode> old = session.events().iterator();
      session.close();
      session.start();
      String task = second.runTask();
      second.send(task, "task-finished", null, false);
      assertFalse(old.hasNext(), "unread iterator adopted the restarted task");
      assertThrows(java.util.NoSuchElementException.class, old::next);
      Iterator<JsonNode> current = session.events().iterator();
      assertEquals(task, current.next().at("/header/task_id").asText());
      assertFalse(current.hasNext());
    }
  }

  @Test
  void cachedPullFrameCannotBeYieldedAfterCloseOrRestart() throws Exception {
    Endpoint first = upgrade();
    Endpoint second = upgrade();
    try (TingWuRealtimeSession session = client.tingwu().realtime(PARAMS)) {
      session.start();
      first.result(first.runTask(), "transcription");
      Iterator<JsonNode> old = session.events().iterator();
      assertTrue(old.hasNext());
      session.close();
      assertEquals("sdk.ws.IllegalState", assertThrows(SdkException.class, old::next).getCode());
      session.start();
      String task = second.runTask();
      second.send(task, "task-finished", null, false);
      assertFalse(old.hasNext(), "cached frame survived task restart");
      assertThrows(java.util.NoSuchElementException.class, old::next);
      Iterator<JsonNode> current = session.events().iterator();
      assertEquals(task, current.next().at("/header/task_id").asText());
      assertFalse(current.hasNext());
    }
  }

  @Test
  void pullBindingIsCapturedAtIteratorCreationNotAccessorRetrieval() throws Exception {
    Endpoint first = upgrade();
    Endpoint second = upgrade();
    try (TingWuRealtimeSession session = client.tingwu().realtime(PARAMS)) {
      session.start();
      first.runTask();
      Iterable<JsonNode> events = session.events();
      session.close();
      session.start();
      String task = second.runTask();
      second.send(task, "task-finished", null, false);
      Iterator<JsonNode> current = events.iterator();
      assertEquals(task, current.next().at("/header/task_id").asText());
      assertFalse(current.hasNext());
    }
  }

  @Test
  @SetEnvironmentVariable(key = "DASHSCOPE_HTTP_MAX_KEEPALIVE_CONNECTIONS", value = "20")
  void rejectedPullAudioRetainsFirstFailureAndEvictsSocket() throws Exception {
    pullSendFailure(session -> session.sendAudioFrame(new byte[] {1}));
  }

  @Test
  @SetEnvironmentVariable(key = "DASHSCOPE_HTTP_MAX_KEEPALIVE_CONNECTIONS", value = "20")
  void rejectedPullStopRetainsFirstFailureAndEvictsSocket() throws Exception {
    pullSendFailure(TingWuRealtimeSession::stop);
  }

  private void pullSendFailure(Consumer<TingWuRealtimeSession> send) throws Exception {
    Endpoint endpoint = upgrade();
    Endpoint replacement = upgrade();
    try (TingWuRealtimeSession session = client.tingwu().realtime(PARAMS)) {
      session.start();
      endpoint.result(endpoint.runTask(), "transcription");
      Iterator<JsonNode> cached = session.events().iterator();
      assertTrue(cached.hasNext());
      Iterator<JsonNode> unread = session.events().iterator();
      WsConnection physical = AudioTestChannels.physical(session);
      FutureTask<RuntimeException> reading =
          new FutureTask<>(
              () -> {
                try {
                  unread.hasNext();
                  return null;
                } catch (RuntimeException failure) {
                  return failure;
                }
              });
      Thread reader = startThread(reading);
      awaitThread(
          reader,
          info ->
              info != null
                  && info.getThreadState() == Thread.State.TIMED_WAITING
                  && Arrays.stream(info.getStackTrace())
                      .anyMatch(
                          frame ->
                              WsConnection.TaskHandle.class.getName().equals(frame.getClassName())
                                  && "recv".equals(frame.getMethodName())));
      SdkException original;
      synchronized (session) {
        // The real socket teardown wakes the reader, but it cannot process that wakeup
        // before the rejected send reserves the first cause under the session monitor.
        physical.close();
        original = assertThrows(SdkException.class, () -> send.accept(session));
      }
      assertSame(original, reading.get(2, TimeUnit.SECONDS));
      assertTrue(endpoint.closed.await(5, TimeUnit.SECONDS), "poisoned socket stayed open");
      assertFalse(physical.isIdleEligible());
      for (int read = 0; read < 3; read++) {
        assertSame(original, assertThrows(SdkException.class, cached::hasNext));
        assertSame(original, assertThrows(SdkException.class, cached::next));
        assertSame(original, assertThrows(SdkException.class, unread::hasNext));
        Iterator<JsonNode> fresh = session.events().iterator();
        assertSame(original, assertThrows(SdkException.class, fresh::hasNext));
        assertSame(original, assertThrows(SdkException.class, fresh::next));
        assertSame(
            original,
            assertThrows(SdkException.class, () -> session.sendAudioFrame(new byte[] {2})));
        assertSame(original, assertThrows(SdkException.class, session::stop));
      }
      try (TingWuRealtimeSession borrower = client.tingwu().realtime(PARAMS)) {
        borrower.start();
        assertNotSame(physical, AudioTestChannels.physical(borrower));
        String task = replacement.runTask();
        replacement.send(task, "task-finished", null, false);
        Iterator<JsonNode> frames = borrower.events().iterator();
        assertEquals(task, frames.next().at("/header/task_id").asText());
        assertFalse(frames.hasNext());
      }
      session.start();
      String task = replacement.runTask();
      session.sendAudioFrame(new byte[] {3});
      session.stop();
      replacement.nextCommand("finish-task");
      replacement.send(task, "task-finished", null, false);
      assertFalse(unread.hasNext(), "old failure leaked into restarted task");
      assertFalse(cached.hasNext(), "old cached frame leaked into restarted task");
      Iterator<JsonNode> frames = session.events().iterator();
      assertEquals(task, frames.next().at("/header/task_id").asText());
      assertFalse(frames.hasNext());
      assertEquals(2, server.getRequestCount());
    }
  }

  @Test
  void pullReceiveFailureRetainsFirstCauseForReadsAndSends() throws Exception {
    Endpoint endpoint = upgrade();
    try (TingWuRealtimeSession session = client.tingwu().realtime(PARAMS)) {
      session.start();
      endpoint.runTask();
      Iterator<JsonNode> frames = session.events().iterator();
      assertTrue(endpoint.socket.send("{}"));
      SdkException original = assertThrows(SdkException.class, frames::hasNext);
      assertEquals("sdk.ws.ProtocolError", original.getCode());
      for (int read = 0; read < 3; read++) {
        assertSame(original, assertThrows(SdkException.class, frames::hasNext));
        assertSame(original, assertThrows(SdkException.class, frames::next));
        assertSame(
            original,
            assertThrows(SdkException.class, () -> session.events().iterator().hasNext()));
        assertSame(
            original,
            assertThrows(SdkException.class, () -> session.sendAudioFrame(new byte[] {1})));
        assertSame(original, assertThrows(SdkException.class, session::stop));
      }
    }
  }

  @Test
  void pullStopPreservesPendingTaskFinishedAndFailed() throws Exception {
    pendingPullTerminal(TingWuRealtimeSession::stop);
  }

  @Test
  void pullAudioRejectionPreservesPendingTaskFinishedAndFailed() throws Exception {
    pendingPullTerminal(
        session -> assertThrows(SdkException.class, () -> session.sendAudioFrame(new byte[] {1})));
  }

  private void pendingPullTerminal(Consumer<TingWuRealtimeSession> send) throws Exception {
    for (boolean failed : new boolean[] {false, true}) {
      for (boolean closePeer : new boolean[] {false, true}) {
        Endpoint endpoint = upgrade();
        try (TingWuRealtimeSession session = client.tingwu().realtime(PARAMS)) {
          session.start();
          String task = endpoint.runTask();
          Iterator<JsonNode> frames = session.events().iterator();
          TaskChannel ch = AudioTestChannels.channel(session);
          endpoint.send(task, failed ? "task-failed" : "task-finished", null, failed);
          awaitCondition(ch::isTerminalReceived);
          if (closePeer) {
            assertTrue(endpoint.socket.close(1000, "done"));
            java.util.concurrent.atomic.AtomicBoolean peerClosed =
                (java.util.concurrent.atomic.AtomicBoolean)
                    connectionField(AudioTestChannels.physical(ch), "peerCloseNotified");
            awaitCondition(peerClosed::get);
          }
          send.accept(session);
          assertNull(endpoint.commands.poll(50, TimeUnit.MILLISECONDS), "late finish was sent");
          if (failed) {
            ApiStatusException error = assertThrows(ApiStatusException.class, frames::hasNext);
            assertEquals("TaskFailed", error.getCode());
            assertEquals("header failure", error.getMessage());
            assertEquals("task-request", error.getRequestId());
          } else {
            assertEquals("task-finished", frames.next().at("/header/event").asText());
            assertFalse(frames.hasNext());
          }
        }
      }
    }
  }

  @Test
  void pullAlreadyBlockedInReceiveReturnsEofOnLocalClose() throws Exception {
    Endpoint endpoint = upgrade();
    try (TingWuRealtimeSession session = client.tingwu().realtime(PARAMS)) {
      session.start();
      endpoint.result(endpoint.runTask(), "transcription");
      Iterator<JsonNode> events = session.events().iterator();
      assertEquals("transcription", events.next().at("/payload/output/action").asText());
      FutureTask<Boolean> reading = new FutureTask<>(events::hasNext);
      Thread reader = startThread(reading);
      awaitThread(
          reader,
          info ->
              info != null
                  && info.getThreadState() == Thread.State.TIMED_WAITING
                  && Arrays.stream(info.getStackTrace())
                      .anyMatch(
                          frame ->
                              WsConnection.TaskHandle.class.getName().equals(frame.getClassName())
                                  && "recv".equals(frame.getMethodName())));
      session.close();
      assertFalse(reading.get(2, TimeUnit.SECONDS));
    }
  }

  @Test
  void abnormalSendRejectionStillFailsListenerButLocalMisuseDoesNot() throws Exception {
    sendWithoutTaskTerminal(TingWuRealtimeSession::stop);
  }

  private void sendWithoutTaskTerminal(Consumer<TingWuRealtimeSession> send) throws Exception {
    Endpoint endpoint = upgrade();
    Gate listener = new Gate();
    try (TingWuRealtimeSession session = client.tingwu().realtime(PARAMS)) {
      session.setListener(listener);
      assertThrows(SdkException.class, () -> session.sendAudioFrame(new byte[] {1}));
      assertFalse(session.awaitCompletion(Duration.ZERO));
      session.start();
      endpoint.runTask();
      SdkException sendFailure;
      try {
        await(listener.entered);
        AudioTestChannels.physical(session).close();
        sendFailure = assertThrows(SdkException.class, () -> send.accept(session));
      } finally {
        listener.release.countDown();
      }
      assertTrue(session.awaitCompletion(WAIT));
      assertEquals(Arrays.asList("connected", "error"), listener.calls);
      assertSame(sendFailure, listener.errors.get(0));
    }
  }

  private Endpoint upgrade() {
    return upgrade(false);
  }

  private Endpoint upgrade(boolean rejectStart) {
    return upgrade(rejectStart, true);
  }

  private Endpoint upgrade(boolean rejectStart, boolean acknowledgeStart) {
    Endpoint endpoint = new Endpoint(rejectStart, acknowledgeStart);
    server.enqueue(
        new MockResponse().setHeader("x-request-id", "upgrade-id").withWebSocketUpgrade(endpoint));
    return endpoint;
  }

  private static Object connectionField(WsConnection connection, String name) throws Exception {
    Field field = WsConnection.class.getDeclaredField(name);
    field.setAccessible(true);
    return field.get(connection);
  }

  private static Thread startThread(FutureTask<?> task) {
    Thread thread = new Thread(task);
    thread.setDaemon(true);
    thread.start();
    return thread;
  }

  private static boolean blockedOn(ThreadInfo info, Object lock) {
    return info != null
        && info.getThreadState() == Thread.State.BLOCKED
        && info.getLockInfo() != null
        && info.getLockInfo().getIdentityHashCode() == System.identityHashCode(lock);
  }

  private static void awaitThread(Thread thread, Predicate<ThreadInfo> ready)
      throws InterruptedException {
    long deadline = System.nanoTime() + WAIT.toNanos();
    do {
      if (ready.test(ManagementFactory.getThreadMXBean().getThreadInfo(thread.getId(), 32))) {
        return;
      }
      TimeUnit.MILLISECONDS.sleep(1);
    } while (System.nanoTime() - deadline < 0);
    throw new AssertionError("thread did not reach test barrier: " + thread);
  }

  @FunctionalInterface
  private interface Interruptible {
    void run() throws InterruptedException;
  }

  private static void await(CountDownLatch latch) {
    try {
      assertTrue(latch.await(5, TimeUnit.SECONDS), "timed out waiting for callback");
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new AssertionError(e);
    }
  }

  private static class Recorder implements TingWuRealtimeListener {
    final List<String> calls = new ArrayList<>();
    final List<Thread> threads = new ArrayList<>();
    final List<JsonNode> frames = new ArrayList<>();
    final List<Throwable> errors = new ArrayList<>();
    final List<WsConnectionInfo> connections = new ArrayList<>();

    private void record(String call) {
      calls.add(call);
      threads.add(Thread.currentThread());
    }

    @Override
    public void onConnected(WsConnectionInfo info) {
      connections.add(info);
      record("connected");
    }

    @Override
    public void onEvent(JsonNode event) {
      frames.add(event);
      JsonNode action = event.at("/payload/output/action");
      record(action.isTextual() ? action.asText() : event.at("/header/event").asText());
    }

    @Override
    public void onComplete() {
      record("complete");
    }

    @Override
    public void onError(Throwable error) {
      errors.add(error);
      record("error");
    }
  }

  private static final class Gate extends Recorder {
    final CountDownLatch entered = new CountDownLatch(1);
    final CountDownLatch release = new CountDownLatch(1);

    @Override
    public void onConnected(WsConnectionInfo info) {
      super.onConnected(info);
      entered.countDown();
      await(release);
    }
  }

  private static final class Endpoint extends WebSocketListener {
    final BlockingQueue<JsonNode> commands = new LinkedBlockingQueue<>();
    final CountDownLatch closed = new CountDownLatch(1);
    final boolean rejectStart;
    volatile boolean acknowledgeStart;
    volatile WebSocket socket;
    volatile Thread ioThread;

    Endpoint(boolean rejectStart, boolean acknowledgeStart) {
      this.rejectStart = rejectStart;
      this.acknowledgeStart = acknowledgeStart;
    }

    @Override
    public void onOpen(WebSocket webSocket, Response response) {
      socket = webSocket;
    }

    @Override
    public void onMessage(WebSocket webSocket, String text) {
      try {
        ioThread = Thread.currentThread();
        JsonNode frame = JSON.readTree(text);
        commands.add(frame);
        if (acknowledgeStart && "run-task".equals(frame.at("/header/action").asText())) {
          send(
              frame.at("/header/task_id").asText(),
              rejectStart ? "task-failed" : "task-started",
              null,
              rejectStart);
        }
      } catch (IOException e) {
        throw new AssertionError(e);
      }
    }

    @Override
    public void onClosing(WebSocket webSocket, int code, String reason) {
      webSocket.close(code, reason);
    }

    @Override
    public void onClosed(WebSocket socket, int code, String reason) {
      closed.countDown();
    }

    @Override
    public void onFailure(WebSocket socket, Throwable error, Response response) {
      closed.countDown();
    }

    JsonNode nextCommand(String action) throws InterruptedException {
      JsonNode command = commands.poll(5, TimeUnit.SECONDS);
      assertNotNull(command, "missing " + action);
      assertEquals(action, command.at("/header/action").asText());
      return command;
    }

    String runTask() throws InterruptedException {
      return nextCommand("run-task").at("/header/task_id").asText();
    }

    void result(String task, String action) {
      send(task, "result-generated", action, false);
    }

    void send(String task, String event, String action, boolean headerFailure) {
      ObjectNode frame = JSON.createObjectNode();
      ObjectNode header = frame.putObject("header");
      header.put("task_id", task).put("event", event).put("request_id", "task-request");
      if (headerFailure) {
        header.put("error_code", "TaskFailed").put("error_message", "header failure");
      }
      ObjectNode payload = frame.putObject("payload");
      if (action != null) {
        ObjectNode output = payload.putObject("output").put("action", action);
        if ("task-failed".equals(action)) {
          output.put("errorCode", "TaskFailed").put("errorMessage", "payload failure");
        }
      }
      assertTrue(socket.send(frame.toString()));
    }
  }
}
