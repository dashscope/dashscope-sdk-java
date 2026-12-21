// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.config.ConfigResolver;
import com.alibaba.dashscope.errors.ApiConnectionException;
import com.alibaba.dashscope.errors.PermissionDeniedException;
import com.alibaba.dashscope.errors.SdkException;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.transport.ws.TaskChannel;
import com.alibaba.dashscope.transport.ws.TaskEvent;
import com.alibaba.dashscope.transport.ws.WsConnection;
import com.alibaba.dashscope.transport.ws.WsSession;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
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

/** MockWebServer ws-upgrade tests for the demultiplexing transport (audio design §11). */
@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class WsTransportMockTest {
  private static final Duration RECV_TIMEOUT = Duration.ofSeconds(10);

  private MockWebServer server;
  private HttpTransport transport;

  @BeforeEach
  void setUp() throws IOException {
    server = new MockWebServer();
    server.start();
    transport =
        new HttpTransport(
            ConfigResolver.resolve(
                ClientOptions.builder()
                    .apiKey("test-key")
                    .baseUrl(server.url("/").toString())
                    .wsBaseUrl(server.url("/api-ws/v1/inference").toString())
                    .build()));
  }

  @AfterEach
  void tearDown() throws IOException {
    transport.close();
    server.shutdown();
  }

  /** Captures the server-side socket on upgrade. */
  private static final class ServerSocket extends WebSocketListener {
    final CountDownLatch opened = new CountDownLatch(1);
    final AtomicReference<WebSocket> socket = new AtomicReference<>();
    final CountDownLatch closed = new CountDownLatch(1);
    final AtomicReference<Throwable> failure = new AtomicReference<>();

    @Override
    public void onOpen(WebSocket webSocket, okhttp3.Response response) {
      socket.set(webSocket);
      opened.countDown();
    }

    @Override
    public void onClosing(WebSocket webSocket, int code, String reason) {
      webSocket.close(code, reason);
    }

    @Override
    public void onClosed(WebSocket webSocket, int code, String reason) {
      // Receiving a Close frame is not enough: only onClosed confirms the full handshake.
      closed.countDown();
    }

    @Override
    public void onFailure(WebSocket webSocket, Throwable t, okhttp3.Response response) {
      failure.set(t);
    }

    void awaitOpen() throws InterruptedException {
      assertTrue(opened.await(10, TimeUnit.SECONDS), "server socket never opened");
    }

    void awaitClosed() throws InterruptedException {
      assertTrue(
          closed.await(5, TimeUnit.SECONDS),
          () -> "server onClosed never fired; failure=" + failure.get());
      assertNull(failure.get(), "graceful close must not cause server onFailure");
    }

    void sendEvent(String taskId, String event) {
      socket
          .get()
          .send(
              "{\"header\":{\"task_id\":\""
                  + taskId
                  + "\",\"event\":\""
                  + event
                  + "\"},"
                  + "\"payload\":{\"output\":{},\"usage\":{}}}");
    }

    void sendFailed(String taskId, String code, String message) {
      socket
          .get()
          .send(
              "{\"header\":{\"task_id\":\""
                  + taskId
                  + "\",\"event\":\"task-failed\","
                  + "\"error_code\":\""
                  + code
                  + "\",\"error_message\":\""
                  + message
                  + "\"},"
                  + "\"payload\":{}}");
    }
  }

  private ServerSocket enqueueUpgrade() {
    ServerSocket listener = new ServerSocket();
    server.enqueue(new MockResponse().withWebSocketUpgrade(listener));
    return listener;
  }

  private static <T> T connectionResource(WsConnection conn, String name, Class<T> type)
      throws ReflectiveOperationException {
    // Observe/control the real connection resources without production test hooks.
    Field field = WsConnection.class.getDeclaredField(name);
    field.setAccessible(true);
    return type.cast(field.get(conn));
  }

  private static void awaitReaderStopped(Thread reader) throws InterruptedException {
    reader.join(1000);
    assertFalse(reader.isAlive(), "connection close leaked its demux reader");
  }

  private static void replaceConnectionResource(WsConnection conn, String name, Object value)
      throws ReflectiveOperationException {
    Field field = WsConnection.class.getDeclaredField(name);
    field.setAccessible(true);
    field.set(conn, value);
  }

  private static final class GatedTasks extends ConcurrentHashMap<String, WsConnection.TaskHandle> {
    final CountDownLatch entered = new CountDownLatch(1);
    final CountDownLatch proceed = new CountDownLatch(1);
    final AtomicBoolean armed = new AtomicBoolean(true);
    RuntimeException failure;

    @Override
    public Collection<WsConnection.TaskHandle> values() {
      if (armed.compareAndSet(true, false)) {
        entered.countDown();
        try {
          if (!proceed.await(5, TimeUnit.SECONDS)) {
            throw new AssertionError("task map gate was not released");
          }
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          throw new AssertionError(e);
        }
        if (failure != null) {
          throw failure;
        }
      }
      return super.values();
    }
  }

  private static final class GatedLookupTasks
      extends ConcurrentHashMap<String, WsConnection.TaskHandle> {
    final CountDownLatch entered = new CountDownLatch(1);
    final CountDownLatch proceed = new CountDownLatch(1);

    @Override
    public WsConnection.TaskHandle get(Object key) {
      WsConnection.TaskHandle handle = super.get(key);
      if ("closing-task".equals(key)) {
        entered.countDown();
        try {
          if (!proceed.await(5, TimeUnit.SECONDS)) {
            throw new AssertionError("task lookup gate was not released");
          }
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          throw new AssertionError(e);
        }
      }
      return handle;
    }
  }

  @Test
  void lateResultAfterLocalDetachCannotOverflowCloseMarker() throws Exception {
    assertLateEventAfterLocalDetach("result-generated");
  }

  @Test
  void lateTerminalAfterLocalDetachCannotOverflowCloseMarker() throws Exception {
    assertLateEventAfterLocalDetach("task-finished");
  }

  private void assertLateEventAfterLocalDetach(String event) throws Exception {
    ServerSocket peer = enqueueUpgrade();
    GatedLookupTasks tasks = new GatedLookupTasks();
    try (WsConnection conn =
        new WsConnection(transport, transport.config().getWsBaseUrl(), "audio", null)) {
      peer.awaitOpen();
      replaceConnectionResource(conn, "tasks", tasks);
      TaskChannel closing = conn.attach("closing-task", 1);
      TaskChannel other = conn.attach("other-task", 1);
      peer.sendEvent("closing-task", event);
      assertTrue(tasks.entered.await(5, TimeUnit.SECONDS));
      closing.close();
      tasks.proceed.countDown();
      peer.sendEvent("other-task", "result-generated");
      TaskEvent received = assertDoesNotThrow(() -> other.recv(RECV_TIMEOUT));
      assertEquals("result-generated", received.getEvent());
      assertEquals(TaskEvent.Kind.LOCAL_CLOSED, closing.recv(Duration.ZERO).getKind());
      assertNull(closing.recv(Duration.ZERO));
      conn.attach("next-task").close();
    } finally {
      tasks.proceed.countDown();
    }
  }

  private static final class GatedOverflowQueue extends LinkedBlockingQueue<TaskEvent> {
    final CountDownLatch failureOffered = new CountDownLatch(1);
    final CountDownLatch proceed = new CountDownLatch(1);
    final AtomicBoolean armed = new AtomicBoolean(true);

    GatedOverflowQueue() {
      super(1);
    }

    @Override
    public boolean offer(TaskEvent event) {
      boolean accepted = super.offer(event);
      if (event.getKind() == TaskEvent.Kind.FAILURE && armed.compareAndSet(true, false)) {
        failureOffered.countDown();
        try {
          if (!proceed.await(5, TimeUnit.SECONDS)) {
            throw new AssertionError("overflow gate was not released");
          }
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          throw new AssertionError(e);
        }
      }
      return accepted;
    }
  }

  @Test
  void receiverCloseDuringOverflowPreservesConnectionFailureForCoTenants() throws Exception {
    ServerSocket peer = enqueueUpgrade();
    GatedOverflowQueue inbox = new GatedOverflowQueue();
    Thread closer = null;
    try (WsConnection conn =
        new WsConnection(transport, transport.config().getWsBaseUrl(), "audio", null)) {
      peer.awaitOpen();
      TaskChannel binary = conn.attach("binary-task", 1);
      TaskChannel other = conn.attach("other-task");
      conn.claimBinaryUplink("binary-task");
      Field queue = binary.getClass().getDeclaredField("inbox");
      queue.setAccessible(true);
      queue.set(binary, inbox);
      peer.sendEvent("binary-task", "result-generated");
      peer.sendEvent("binary-task", "result-generated");
      assertTrue(inbox.failureOffered.await(5, TimeUnit.SECONDS));
      SdkException failure = assertThrows(SdkException.class, () -> binary.recv(RECV_TIMEOUT));
      assertEquals("sdk.ws.QueueCapacityExceeded", failure.getCode());
      closer = new Thread(binary::close, "overflow-receiver-close");
      closer.start();
      AtomicBoolean closed = connectionResource(conn, "closed", AtomicBoolean.class);
      long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
      while (!closed.get() && System.nanoTime() < deadline) {
        Thread.yield();
      }
      assertTrue(closed.get(), "receiver close did not terminate the connection");
      inbox.proceed.countDown();
      closer.join(3000);
      assertFalse(closer.isAlive());
      assertSame(failure, assertThrows(RuntimeException.class, () -> other.recv(RECV_TIMEOUT)));
      assertSame(failure, assertThrows(RuntimeException.class, () -> binary.sendText("{}")));
    } finally {
      inbox.proceed.countDown();
      if (closer != null) {
        closer.join(3000);
        assertFalse(closer.isAlive());
      }
    }
  }

  @Test
  void implicitBinaryRoutingSurvivesConcurrentLastTaskDetach() throws Exception {
    ServerSocket peer = enqueueUpgrade();
    WsConnection conn =
        new WsConnection(transport, transport.config().getWsBaseUrl(), "audio", null);
    WebSocket clientSocket = connectionResource(conn, "socket", WebSocket.class);
    Thread reader = connectionResource(conn, "reader", Thread.class);
    GatedTasks tasks = new GatedTasks();
    AtomicReference<Throwable> uncaught = new AtomicReference<>();
    reader.setUncaughtExceptionHandler((thread, failure) -> uncaught.set(failure));
    try {
      peer.awaitOpen();
      replaceConnectionResource(conn, "tasks", tasks);
      TaskChannel handle = conn.attach("task-detach");
      assertTrue(peer.socket.get().send(ByteString.of(new byte[] {1})));
      assertTrue(tasks.entered.await(5, TimeUnit.SECONDS));
      // The old size()==1 check has completed, but the iterator has not been created.
      handle.close();
      tasks.proceed.countDown();
      awaitReaderStopped(reader);

      assertNull(uncaught.get(), "last-task detach crashed the only demux reader");
      assertEquals(TaskEvent.Kind.LOCAL_CLOSED, handle.recv(Duration.ZERO).getKind());
      assertThrows(SdkException.class, () -> conn.attach("task-after-detach"));
    } finally {
      tasks.proceed.countDown();
      try {
        conn.close();
      } finally {
        clientSocket.cancel();
      }
    }
  }

  @Test
  void unexpectedReaderRuntimeFailureClosesConnectionAndBroadcastsOnce() throws Exception {
    ServerSocket peer = enqueueUpgrade();
    WsConnection conn =
        new WsConnection(transport, transport.config().getWsBaseUrl(), "audio", null);
    WebSocket clientSocket = connectionResource(conn, "socket", WebSocket.class);
    Thread reader = connectionResource(conn, "reader", Thread.class);
    GatedTasks tasks = new GatedTasks();
    RuntimeException injected = new IllegalStateException("unexpected routing failure");
    tasks.failure = injected;
    tasks.proceed.countDown();
    AtomicReference<Throwable> uncaught = new AtomicReference<>();
    reader.setUncaughtExceptionHandler((thread, failure) -> uncaught.set(failure));
    try {
      peer.awaitOpen();
      replaceConnectionResource(conn, "tasks", tasks);
      TaskChannel first = conn.attach("task-a");
      assertTrue(peer.socket.get().send(ByteString.of(new byte[] {1})));
      awaitReaderStopped(reader);

      assertNull(uncaught.get(), "unexpected routing failure escaped the demux reader");
      assertSame(injected, assertThrows(RuntimeException.class, () -> first.recv(Duration.ZERO)));
      assertThrows(SdkException.class, () -> conn.attach("task-after-failure"));
      conn.close();
      conn.close();
      assertNull(first.recv(Duration.ZERO), "close broadcast a second connection failure");
    } finally {
      try {
        conn.close();
      } finally {
        clientSocket.cancel();
      }
    }
  }

  private static final class GatedRawQueue extends LinkedBlockingQueue<Object> {
    final CountDownLatch takeEntered = new CountDownLatch(1);
    final CountDownLatch takeProceed = new CountDownLatch(1);
    final AtomicBoolean gateNextOffer = new AtomicBoolean(false);
    final CountDownLatch offerEntered = new CountDownLatch(1);
    final CountDownLatch offerProceed = new CountDownLatch(1);

    GatedRawQueue(int capacity) {
      super(capacity);
    }

    @Override
    public Object take() throws InterruptedException {
      takeEntered.countDown();
      takeProceed.await();
      return super.take();
    }

    @Override
    public boolean offer(Object item) {
      if (gateNextOffer.compareAndSet(true, false)) {
        offerEntered.countDown();
        try {
          if (!offerProceed.await(5, TimeUnit.SECONDS)) {
            throw new AssertionError("raw offer gate was not released");
          }
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          throw new AssertionError(e);
        }
      }
      return super.offer(item);
    }
  }

  /** Pauses only raw consumption; callbacks still run the real enqueue/termination code. */
  private final class PausedConnection implements AutoCloseable {
    final ServerSocket peer;
    final WsConnection conn;
    final WebSocket socket;
    final WebSocketListener listener;
    final Thread reader;
    final GatedRawQueue queue;

    PausedConnection(int capacity) throws Exception {
      peer = enqueueUpgrade();
      conn = new WsConnection(transport, transport.config().getWsBaseUrl(), "audio", null);
      socket = connectionResource(conn, "socket", WebSocket.class);
      reader = connectionResource(conn, "reader", Thread.class);
      Field listenerField = socket.getClass().getDeclaredField("listener");
      listenerField.setAccessible(true);
      listener = (WebSocketListener) listenerField.get(socket);
      queue = new GatedRawQueue(capacity);
      try {
        peer.awaitOpen();
        TaskChannel wakeup = conn.attach("queue-wakeup");
        @SuppressWarnings("unchecked")
        LinkedBlockingQueue<Object> original =
            connectionResource(conn, "rawQueue", LinkedBlockingQueue.class);
        replaceConnectionResource(conn, "rawQueue", queue);
        Class<?> rawItem = Class.forName(WsConnection.class.getName() + "$RawItem");
        Method text = rawItem.getDeclaredMethod("text", String.class);
        text.setAccessible(true);
        // Wake a reader already in the old queue's take(); if it has not entered take() yet,
        // it goes straight to the new queue. Either schedule is fenced by takeEntered.
        original.offer(
            text.invoke(
                null,
                "{\"header\":{\"task_id\":\"queue-wakeup\",\"event\":\"task-finished\"},\"payload\":{}}"));
        assertTrue(queue.takeEntered.await(5, TimeUnit.SECONDS), "reader did not reach raw gate");
        wakeup.close();
      } catch (Exception | AssertionError failure) {
        close();
        throw failure;
      }
    }

    void audioBacklog(int count) {
      for (int i = 0; i < count; i++) {
        listener.onMessage(socket, ByteString.of(new byte[4096]));
      }
    }

    void assertTerminatedAndEmpty() throws Exception {
      awaitReaderStopped(reader);
      assertTrue(queue.isEmpty(), "terminated connection retained raw frames: " + queue.size());
      listener.onMessage(socket, ByteString.of(new byte[4096]));
      listener.onMessage(socket, "late text");
      listener.onFailure(socket, new IOException("late failure"), null);
      listener.onClosed(socket, 1000, "late close");
      assertTrue(queue.isEmpty(), "callback enqueued a frame after termination");
      assertThrows(SdkException.class, () -> conn.attach("task-too-late"));
    }

    @Override
    public void close() {
      queue.takeProceed.countDown();
      queue.offerProceed.countDown();
      try {
        conn.close();
      } finally {
        // MockWebServer's server socket cannot be cancelled; this is the real client socket.
        socket.cancel();
      }
    }
  }

  @Test
  void localCloseDiscardsRawAudioBacklog() throws Exception {
    try (PausedConnection paused = new PausedConnection(32)) {
      TaskChannel task = paused.conn.attach("task-close");
      paused.audioBacklog(20);
      paused.conn.close();
      paused.assertTerminatedAndEmpty();
      ApiConnectionException failure =
          assertThrows(ApiConnectionException.class, () -> task.recv(Duration.ZERO));
      assertEquals("sdk.ConnectionError", failure.getCode());
      paused.conn.close();
      assertNull(task.recv(Duration.ZERO));
    }
  }

  @Test
  void connectionFailureDiscardsRawAudioAndBroadcastsFirstFailureOnce() throws Exception {
    try (PausedConnection paused = new PausedConnection(32)) {
      TaskChannel first = paused.conn.attach("task-binary");
      TaskChannel second = paused.conn.attach("task-other");
      paused.conn.claimBinaryUplink(first.taskId());
      paused.audioBacklog(20);
      first.close();
      paused.assertTerminatedAndEmpty();
      SdkException failure = assertThrows(SdkException.class, () -> first.recv(Duration.ZERO));
      assertEquals("sdk.ws.IllegalState", failure.getCode());
      assertSame(failure, assertThrows(SdkException.class, () -> second.recv(Duration.ZERO)));
      paused.conn.close();
      paused.conn.close();
      assertNull(first.recv(Duration.ZERO));
      assertNull(second.recv(Duration.ZERO));
    }
  }

  @Test
  void peerFailureDiscardsRawAudioBacklog() throws Exception {
    try (PausedConnection paused = new PausedConnection(32)) {
      TaskChannel first = paused.conn.attach("task-a");
      TaskChannel second = paused.conn.attach("task-b");
      paused.listener.onFailure(paused.socket, new IOException("peer disconnected"), null);
      paused.audioBacklog(20);
      paused.queue.takeProceed.countDown();
      paused.assertTerminatedAndEmpty();
      ApiConnectionException failure =
          assertThrows(ApiConnectionException.class, () -> first.recv(Duration.ZERO));
      assertEquals("sdk.ConnectionError", failure.getCode());
      assertSame(
          failure, assertThrows(ApiConnectionException.class, () -> second.recv(Duration.ZERO)));
      paused.conn.close();
      assertNull(first.recv(Duration.ZERO));
      assertNull(second.recv(Duration.ZERO));
    }
  }

  @Test
  void peerCloseDiscardsRawAudioBacklog() throws Exception {
    try (PausedConnection paused = new PausedConnection(32)) {
      TaskChannel task = paused.conn.attach("task-close");
      paused.listener.onClosed(paused.socket, 1000, "finished");
      paused.audioBacklog(20);
      paused.queue.takeProceed.countDown();
      paused.assertTerminatedAndEmpty();
      TaskEvent event = task.recv(Duration.ZERO);
      assertNotNull(event);
      assertEquals(TaskEvent.Kind.CLOSED, event.getKind());
      assertEquals("finished", event.getCloseReason());
      paused.conn.close();
      assertNull(task.recv(Duration.ZERO));
    }
  }

  @Test
  void constructorAbortDiscardsRawAudioBacklogAndRejectsLateCallbacks() throws Exception {
    try (PausedConnection paused = new PausedConnection(32)) {
      paused.audioBacklog(20);
      // Exercise the same cleanup used when awaitOpen fails and no instance is returned.
      Method abort = WsConnection.class.getDeclaredMethod("abortReader");
      abort.setAccessible(true);
      abort.invoke(paused.conn);
      paused.assertTerminatedAndEmpty();
    }
  }

  @Test
  void inFlightRawOfferCannotRetainAudioAfterConnectionFailure() throws Exception {
    try (PausedConnection paused = new PausedConnection(32)) {
      TaskChannel task = paused.conn.attach("task-binary");
      paused.conn.claimBinaryUplink(task.taskId());
      AtomicReference<Throwable> workerFailure = new AtomicReference<>();
      CountDownLatch failed = new CountDownLatch(1);
      paused.queue.gateNextOffer.set(true);
      Thread callback =
          new Thread(
              () -> {
                try {
                  paused.listener.onMessage(paused.socket, ByteString.of(new byte[4096]));
                } catch (Throwable failure) {
                  workerFailure.set(failure);
                }
              },
              "ws-gated-callback");
      Thread terminator =
          new Thread(
              () -> {
                try {
                  task.close();
                } catch (Throwable failure) {
                  workerFailure.set(failure);
                } finally {
                  failed.countDown();
                }
              },
              "ws-concurrent-failure");
      callback.setDaemon(true);
      terminator.setDaemon(true);
      try {
        callback.start();
        assertTrue(paused.queue.offerEntered.await(5, TimeUnit.SECONDS));
        terminator.start();
        // Before the fix, failure completes while offer is paused. With the fix, termination
        // must wait on the enqueue lock owned by this callback. Observe either state, not time.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        boolean ordered = false;
        while (System.nanoTime() < deadline) {
          ThreadInfo info = ManagementFactory.getThreadMXBean().getThreadInfo(terminator.getId());
          if (failed.getCount() == 0
              || (info != null && info.getLockOwnerId() == callback.getId())) {
            ordered = true;
            break;
          }
          Thread.yield();
        }
        assertTrue(ordered, "termination neither completed nor waited for the in-flight offer");
        paused.queue.offerProceed.countDown();
        callback.join(1000);
        terminator.join(1000);
        assertFalse(callback.isAlive());
        assertFalse(terminator.isAlive());
        assertNull(workerFailure.get());
        paused.assertTerminatedAndEmpty();
      } finally {
        paused.queue.offerProceed.countDown();
        callback.join(1000);
        terminator.join(1000);
      }
    }
  }

  @Test
  void peerCloseCallbacksShareOneRawSlotNearCapacity() throws Exception {
    try (PausedConnection paused = new PausedConnection(16)) {
      TaskChannel task = paused.conn.attach("task-close");
      paused.audioBacklog(15);
      paused.listener.onClosing(paused.socket, 1000, "finished");
      paused.listener.onClosed(paused.socket, 1000, "finished");
      paused.listener.onClosing(paused.socket, 1000, "finished");
      paused.listener.onClosed(paused.socket, 1000, "finished");
      paused.peer.awaitClosed();

      assertFalse(
          connectionResource(paused.conn, "closed", AtomicBoolean.class).get(),
          "duplicate peer-close notification overflowed the raw queue");
      assertEquals(16, paused.queue.size(), "peer close must occupy only the final free slot");
      paused.queue.takeProceed.countDown();
      for (int i = 0; i < 15; i++) {
        TaskEvent audio = task.recv(RECV_TIMEOUT);
        assertNotNull(audio);
        assertEquals(TaskEvent.Kind.BINARY, audio.getKind());
      }
      TaskEvent closed = task.recv(RECV_TIMEOUT);
      assertNotNull(closed);
      assertEquals(TaskEvent.Kind.CLOSED, closed.getKind());
      assertEquals(1000, closed.getCloseCode());
      assertEquals("finished", closed.getCloseReason());
      paused.assertTerminatedAndEmpty();
      paused.conn.close();
      paused.conn.close();
      assertNull(task.recv(Duration.ZERO), "repeated close published another terminal event");
    }
  }

  @Test
  void dedicatedPeerCloseCompletesHandshakeWithoutDuplicateQueueEvents() throws Exception {
    ServerSocket peer = enqueueUpgrade();
    try (WsSession session =
        new WsSession(
            transport,
            transport.config().getWsBaseUrl(),
            "task-close",
            "audio",
            RequestOptions.builder().wsQueueCapacity(1).build())) {
      peer.awaitOpen();
      peer.socket.get().close(1000, "finished");
      peer.awaitClosed();
      TaskEvent closed = session.recv(RECV_TIMEOUT);
      assertNotNull(closed);
      assertEquals(TaskEvent.Kind.CLOSED, closed.getKind());
      assertNull(session.recv(Duration.ZERO));
      assertThrows(SdkException.class, () -> session.sendText("{}"));
    }
  }

  @Test
  void multipleTasksShareOneConnectionAndDemux() throws Exception {
    ServerSocket serverSocket = enqueueUpgrade();
    try (WsConnection conn =
        new WsConnection(transport, transport.config().getWsBaseUrl(), "audio", null)) {
      serverSocket.awaitOpen();
      TaskChannel asr = conn.attach("task-asr");
      TaskChannel tts = conn.attach("task-tts");
      TaskChannel json3 = conn.attach("task-json");

      // Interleave events for the three tasks; each handle must receive only its own.
      serverSocket.sendEvent("task-asr", "task-started");
      serverSocket.sendEvent("task-tts", "task-started");
      serverSocket.sendEvent("task-json", "task-started");
      serverSocket.sendEvent("task-tts", "result-generated");
      serverSocket.sendEvent("task-asr", "result-generated");
      serverSocket.sendEvent("task-json", "result-generated");
      serverSocket.sendEvent("task-json", "task-finished");
      serverSocket.sendEvent("task-asr", "task-finished");
      serverSocket.sendEvent("task-tts", "task-finished");

      for (TaskChannel handle : new TaskChannel[] {asr, tts, json3}) {
        TaskEvent started = handle.recv(RECV_TIMEOUT);
        assertNotNull(started);
        assertEquals("task-started", started.getEvent());
        assertEquals(handle.taskId(), started.getTaskId());

        TaskEvent result = handle.recv(RECV_TIMEOUT);
        assertNotNull(result);
        assertEquals("result-generated", result.getEvent());

        TaskEvent finished = handle.recv(RECV_TIMEOUT);
        assertNotNull(finished);
        assertEquals("task-finished", finished.getEvent());
      }
    }
  }

  @Test
  void sharedConnectionSurvivesIdlePeriodBeyondHttpReadTimeout() throws Exception {
    // Design §5: WsConnection sockets block forever on read; the configured HTTP timeout must
    // not kill the demux reader during a quiet period (regression: inherited readTimeout).
    // The 1200ms idle also exceeds the inherited 500ms callTimeout, so both timeout paths are
    // covered. This is an end-to-end behavioral guard: it pins observable behavior (against
    // future okhttp upgrades), not the explicit readTimeout(0)/callTimeout(0) lines themselves.
    ServerSocket serverSocket = enqueueUpgrade();
    try (HttpTransport shortTimeout =
            new HttpTransport(
                ConfigResolver.resolve(
                    ClientOptions.builder()
                        .apiKey("test-key")
                        .baseUrl(server.url("/").toString())
                        .wsBaseUrl(server.url("/api-ws/v1/inference").toString())
                        .timeout(Duration.ofMillis(500))
                        .build()));
        WsConnection conn =
            new WsConnection(shortTimeout, shortTimeout.config().getWsBaseUrl(), "audio", null)) {
      serverSocket.awaitOpen();
      TaskChannel handle = conn.attach("task-idle");
      Thread.sleep(1200);
      serverSocket.sendEvent("task-idle", "result-generated");
      TaskEvent event = handle.recv(RECV_TIMEOUT);
      assertNotNull(event);
      assertEquals("result-generated", event.getEvent());
    }
  }

  @Test
  void concurrentReceiversOnSharedConnection() throws Exception {
    ServerSocket serverSocket = enqueueUpgrade();
    try (WsConnection conn =
        new WsConnection(transport, transport.config().getWsBaseUrl(), "audio", null)) {
      serverSocket.awaitOpen();
      int taskCount = 4;
      int eventsPerTask = 5;
      TaskChannel[] handles = new TaskChannel[taskCount];
      for (int i = 0; i < taskCount; i++) {
        handles[i] = conn.attach("task-" + i);
      }
      List<AssertionError> failures = new CopyOnWriteArrayList<>();
      CountDownLatch done = new CountDownLatch(taskCount);
      for (TaskChannel handle : handles) {
        new Thread(
                () -> {
                  try {
                    for (int i = 0; i < eventsPerTask; i++) {
                      TaskEvent event = handle.recv(RECV_TIMEOUT);
                      assertNotNull(event);
                      assertEquals(handle.taskId(), event.getTaskId());
                    }
                  } catch (AssertionError e) {
                    failures.add(e);
                  } finally {
                    done.countDown();
                  }
                })
            .start();
      }
      for (int round = 0; round < eventsPerTask; round++) {
        for (int i = 0; i < taskCount; i++) {
          serverSocket.sendEvent("task-" + i, "result-generated");
        }
      }
      assertTrue(done.await(15, TimeUnit.SECONDS), "receivers did not finish");
      assertTrue(failures.isEmpty(), "receiver failures: " + failures);
    }
  }

  @Test
  void binaryDownlinkRoutesToSingleActiveTask() throws Exception {
    ServerSocket serverSocket = enqueueUpgrade();
    try (WsConnection conn =
        new WsConnection(transport, transport.config().getWsBaseUrl(), "audio", null)) {
      serverSocket.awaitOpen();
      TaskChannel only = conn.attach("task-tts");
      serverSocket.socket.get().send(ByteString.of(new byte[] {1, 2, 3}));
      TaskEvent event = only.recv(RECV_TIMEOUT);
      assertNotNull(event);
      assertEquals(TaskEvent.Kind.BINARY, event.getKind());
      assertEquals(3, event.getBinary().remaining());
    }
  }

  @Test
  void binaryDownlinkWithTwoTasksNeedsClaim() throws Exception {
    ServerSocket serverSocket = enqueueUpgrade();
    try (WsConnection conn =
        new WsConnection(transport, transport.config().getWsBaseUrl(), "audio", null)) {
      serverSocket.awaitOpen();
      TaskChannel a = conn.attach("task-a");
      conn.attach("task-b");
      conn.claimBinaryDownlink("task-a");
      serverSocket.socket.get().send(ByteString.of(new byte[] {9}));
      TaskEvent event = a.recv(RECV_TIMEOUT);
      assertNotNull(event);
      assertEquals(TaskEvent.Kind.BINARY, event.getKind());
    }
  }

  @Test
  void unclaimedBinaryWithMultipleTasksRaises() throws Exception {
    ServerSocket serverSocket = enqueueUpgrade();
    try (WsConnection conn =
        new WsConnection(transport, transport.config().getWsBaseUrl(), "audio", null)) {
      serverSocket.awaitOpen();
      TaskChannel a = conn.attach("task-a");
      conn.attach("task-b");
      serverSocket.socket.get().send(ByteString.of(new byte[] {9}));
      SdkException e = assertThrows(SdkException.class, () -> drainUntilFailure(a));
      assertEquals("sdk.ws.BinaryOwnerConflict", e.getCode());
    }
  }

  private static void drainUntilFailure(TaskChannel channel) {
    // recv rethrows FAILURE events; loop past any non-failure events first.
    for (int i = 0; i < 4; i++) {
      channel.recv(RECV_TIMEOUT);
    }
  }

  @Test
  void unfinishedRawBinaryUplinkDetachFailsAllHandlesWithStableCause() throws Exception {
    assertUnfinishedBinaryDetachFailsAllHandles(true);
  }

  @Test
  void unfinishedRawBinaryDownlinkDetachFailsAllHandlesWithStableCause() throws Exception {
    assertUnfinishedBinaryDetachFailsAllHandles(false);
  }

  private void assertUnfinishedBinaryDetachFailsAllHandles(boolean uplink) throws Exception {
    ServerSocket peer = enqueueUpgrade();
    try (WsConnection connection =
        new WsConnection(transport, transport.config().getWsBaseUrl(), "audio", null)) {
      peer.awaitOpen();
      TaskChannel binary = connection.attach("binary-owner");
      TaskChannel other = connection.attach("raw-co-tenant");
      if (uplink) connection.claimBinaryUplink(binary.taskId());
      else connection.claimBinaryDownlink(binary.taskId());
      binary.close();
      SdkException failure = assertThrows(SdkException.class, () -> other.recv(RECV_TIMEOUT));
      assertEquals("sdk.ws.IllegalState", failure.getCode());
      assertSame(failure, assertThrows(SdkException.class, () -> binary.recv(RECV_TIMEOUT)));
      assertSame(failure, assertThrows(SdkException.class, () -> other.sendText("{}")));
      assertSame(
          failure,
          assertThrows(
              SdkException.class, () -> binary.sendBinary(ByteBuffer.wrap(new byte[] {7}))));
      assertThrows(SdkException.class, () -> connection.attach("unsafe-next-task"));
      Thread reader = connectionResource(connection, "reader", Thread.class);
      reader.join(2000);
      assertFalse(reader.isAlive(), "invalidated raw connection reader leaked");
    }
  }

  @Test
  void secondBinaryUplinkIsRejected() throws Exception {
    ServerSocket serverSocket = enqueueUpgrade();
    try (WsConnection conn =
        new WsConnection(transport, transport.config().getWsBaseUrl(), "audio", null)) {
      serverSocket.awaitOpen();
      TaskChannel a = conn.attach("task-a");
      TaskChannel b = conn.attach("task-b");
      a.sendBinary(ByteBuffer.wrap(new byte[] {1}));
      SdkException e =
          assertThrows(SdkException.class, () -> b.sendBinary(ByteBuffer.wrap(new byte[] {2})));
      assertEquals("sdk.ws.BinaryOwnerConflict", e.getCode());
    }
  }

  @Test
  void binaryLanesAreReleasedAfterTerminalEvent() throws Exception {
    // Regression (04f179b): the owner AtomicReference stores the caller's task_id instance,
    // while release used the equal-but-distinct String parsed from the terminal JSON frame, so
    // the identity-based compareAndSet never released the lane—every later binary task on the
    // same shared connection hit a spurious BinaryOwnerConflict. This test pins that state
    // deterministically: once the terminal event is observable, routeText has already released
    // both lanes (release happens before enqueue, see WsConnection.routeText). Claiming before
    // consuming the event is NOT sound — the uplink is legitimately held until the demux thread
    // processes the terminal frame — so a publish-before-release regression surfaces here only
    // as intermittent BinaryOwnerConflict, not a deterministic red.
    ServerSocket serverSocket = enqueueUpgrade();
    WsConnection conn =
        new WsConnection(transport, transport.config().getWsBaseUrl(), "audio", null);
    WebSocket clientSocket = connectionResource(conn, "socket", WebSocket.class);
    try {
      serverSocket.awaitOpen();
      TaskChannel first = conn.attach("task-first");
      first.sendBinary(ByteBuffer.wrap(new byte[] {1})); // claims the uplink
      conn.claimBinaryDownlink("task-first");

      serverSocket.sendEvent("task-first", "task-finished");
      assertEquals("task-finished", first.recv(RECV_TIMEOUT).getEvent());

      // The next sequential task must be able to claim both released lanes.
      TaskChannel second = conn.attach("task-second");
      second.sendBinary(ByteBuffer.wrap(new byte[] {2}));
      conn.claimBinaryDownlink("task-second");
      first.close();
      first.close(); // Closing the completed handle must not disturb the new lane owner.
      assertNull(first.recv(Duration.ZERO));

      // Claims alone only check local state; real downlink frames prove the socket is reusable.
      serverSocket.sendEvent("task-second", "task-started");
      assertTrue(serverSocket.socket.get().send(ByteString.of(new byte[] {9})));
      serverSocket.sendEvent("task-second", "task-finished");
      TaskEvent started = second.recv(RECV_TIMEOUT);
      assertNotNull(started);
      assertEquals("task-started", started.getEvent());
      TaskEvent binary = second.recv(RECV_TIMEOUT);
      assertNotNull(binary);
      assertEquals(TaskEvent.Kind.BINARY, binary.getKind());
      assertEquals(ByteBuffer.wrap(new byte[] {9}), binary.getBinary());
      TaskEvent finished = second.recv(RECV_TIMEOUT);
      assertNotNull(finished);
      assertEquals("task-finished", finished.getEvent());
      assertEquals(1, server.getRequestCount(), "sequential tasks must use the same socket");

      conn.close();
      serverSocket.awaitClosed();
      assertNull(first.recv(Duration.ZERO), "connection close failed an already completed task");
      assertNull(second.recv(Duration.ZERO), "connection close failed an already completed task");
    } finally {
      try {
        conn.close();
      } finally {
        clientSocket.cancel();
      }
    }
  }

  @Test
  void duplicateTaskIdIsRejected() throws Exception {
    ServerSocket serverSocket = enqueueUpgrade();
    try (WsConnection conn =
        new WsConnection(transport, transport.config().getWsBaseUrl(), "audio", null)) {
      serverSocket.awaitOpen();
      conn.attach("task-a");
      SdkException e = assertThrows(SdkException.class, () -> conn.attach("task-a"));
      assertEquals("sdk.ws.IllegalState", e.getCode());
    }
  }

  @Test
  void taskFailedEventCarriesErrorFields() throws Exception {
    ServerSocket serverSocket = enqueueUpgrade();
    try (WsConnection conn =
        new WsConnection(transport, transport.config().getWsBaseUrl(), "audio", null)) {
      serverSocket.awaitOpen();
      TaskChannel handle = conn.attach("task-a");
      serverSocket.sendFailed("task-a", "InvalidParameter", "bad param");
      TaskEvent event = handle.recv(RECV_TIMEOUT);
      assertNotNull(event);
      assertEquals("task-failed", event.getEvent());
      assertEquals("InvalidParameter", event.getErrorCode());
      assertEquals("bad param", event.getErrorMessage());
    }
  }

  @Test
  void crossTaskEventOnDedicatedSessionIsProtocolError() throws Exception {
    ServerSocket serverSocket = enqueueUpgrade();
    WsSession session =
        new WsSession(transport, transport.config().getWsBaseUrl(), "task-mine", "audio", null);
    try {
      serverSocket.awaitOpen();
      serverSocket.sendEvent("task-other", "result-generated");
      SdkException e = assertThrows(SdkException.class, () -> session.recv(RECV_TIMEOUT));
      assertEquals("sdk.ws.ProtocolError", e.getCode());
    } finally {
      session.close();
    }
  }

  @Test
  void handshakeFailureMapsToStatusException() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(403).setBody("forbidden"));
    PermissionDeniedException e =
        assertThrows(
            PermissionDeniedException.class,
            () ->
                new WsSession(
                    transport, transport.config().getWsBaseUrl(), "task-x", "audio", null));
    assertEquals(403, e.getStatusCode());
  }

  @Test
  void handshakeFailureTerminatesReaderThread() throws Exception {
    long before = liveReaderThreads();
    server.enqueue(new MockResponse().setResponseCode(403).setBody("forbidden"));
    assertThrows(
        PermissionDeniedException.class,
        () -> new WsConnection(transport, transport.config().getWsBaseUrl(), "audio", null));
    // Regression: a failed constructor never hands out the instance, so close() is unreachable —
    // it must cancel the socket and interrupt the demux reader instead of leaking it on take().
    long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
    while (liveReaderThreads() > before && System.nanoTime() < deadline) {
      Thread.sleep(20);
    }
    assertEquals(before, liveReaderThreads(), "dashscope-ws-reader leaked after handshake failure");
  }

  private static long liveReaderThreads() {
    return Thread.getAllStackTraces().keySet().stream()
        .filter(t -> t.isAlive() && t.getName().equals("dashscope-ws-reader"))
        .count();
  }

  @Test
  void repeatedConnectionCloseCompletesHandshakeWithoutDuplicateFailures() throws Exception {
    ServerSocket serverSocket = enqueueUpgrade();
    WsConnection conn =
        new WsConnection(transport, transport.config().getWsBaseUrl(), "audio", null);
    WebSocket clientSocket = connectionResource(conn, "socket", WebSocket.class);
    Thread reader = connectionResource(conn, "reader", Thread.class);
    try {
      serverSocket.awaitOpen();
      TaskChannel first = conn.attach("task-a");
      TaskChannel second = conn.attach("task-b");

      conn.close();
      conn.close();
      serverSocket.awaitClosed();
      awaitReaderStopped(reader);
      conn.close(); // Repeating close after the peer completed the handshake is also harmless.

      for (TaskChannel handle : new TaskChannel[] {first, second}) {
        com.alibaba.dashscope.errors.ApiConnectionException failure =
            assertThrows(
                com.alibaba.dashscope.errors.ApiConnectionException.class,
                () -> handle.recv(RECV_TIMEOUT));
        assertEquals("sdk.ConnectionError", failure.getCode());
        assertNull(handle.recv(Duration.ZERO), "repeated close queued another terminal event");
      }
      SdkException failure = assertThrows(SdkException.class, () -> conn.attach("task-new"));
      assertEquals("sdk.ws.IllegalState", failure.getCode());
    } finally {
      try {
        conn.close();
      } finally {
        clientSocket.cancel();
      }
    }
  }

  @Test
  void peerInitiatedCloseIsAnsweredAndTearsDownConnection() throws Exception {
    ServerSocket serverSocket = enqueueUpgrade();
    WsConnection conn =
        new WsConnection(transport, transport.config().getWsBaseUrl(), "audio", null);
    serverSocket.awaitOpen();
    TaskChannel handle = conn.attach("task-a");
    // Regression: okhttp never answers a peer close frame on its own and close() is a no-op
    // once closed is set, so the demux reader must reply itself; without the reply the socket
    // lingers in CLOSE_WAIT until the server force-closes TCP.
    serverSocket.socket.get().close(1000, "server bye");
    assertTrue(
        serverSocket.closed.await(10, TimeUnit.SECONDS), "client never answered the close frame");
    TaskEvent event = handle.recv(RECV_TIMEOUT);
    assertNotNull(event);
    assertEquals(TaskEvent.Kind.CLOSED, event.getKind());
    assertThrows(SdkException.class, () -> conn.attach("task-b"));
    conn.close(); // must remain a safe no-op after a peer-initiated close
  }

  @Test
  void taskHandleCloseWakesBlockedReceiverImmediately() throws Exception {
    ServerSocket serverSocket = enqueueUpgrade();
    try (WsConnection conn =
        new WsConnection(transport, transport.config().getWsBaseUrl(), "audio", null)) {
      serverSocket.awaitOpen();
      TaskChannel handle = conn.attach("task-close");
      AtomicReference<TaskEvent> received = new AtomicReference<>();
      Thread receiver =
          new Thread(() -> received.set(handle.recv(Duration.ofSeconds(30))), "ws-close-receiver");
      receiver.start();
      Thread.sleep(50);

      handle.close();

      receiver.join(1000);
      assertTrue(!receiver.isAlive(), "close did not wake recv");
      assertNotNull(received.get());
      assertEquals(TaskEvent.Kind.LOCAL_CLOSED, received.get().getKind());
    }
  }

  @Test
  void earlyBinaryOwnerDetachFailsSharedConnection() throws Exception {
    ServerSocket serverSocket = enqueueUpgrade();
    WsConnection conn =
        new WsConnection(transport, transport.config().getWsBaseUrl(), "audio", null);
    try {
      serverSocket.awaitOpen();
      TaskChannel binary = conn.attach("task-binary");
      TaskChannel other = conn.attach("task-other");
      conn.claimBinaryUplink("task-binary");

      binary.close();

      SdkException failure =
          assertThrows(SdkException.class, () -> other.recv(Duration.ofSeconds(1)));
      assertEquals("sdk.ws.IllegalState", failure.getCode());
      assertThrows(SdkException.class, () -> conn.attach("task-new"));
    } finally {
      conn.close();
    }
  }

  @Test
  void terminalTaskCannotSendAgain() throws Exception {
    ServerSocket serverSocket = enqueueUpgrade();
    try (WsConnection conn =
        new WsConnection(transport, transport.config().getWsBaseUrl(), "audio", null)) {
      serverSocket.awaitOpen();
      TaskChannel handle = conn.attach("task-terminal");
      serverSocket.sendEvent("task-terminal", "task-finished");
      assertEquals("task-finished", handle.recv(RECV_TIMEOUT).getEvent());

      SdkException failure = assertThrows(SdkException.class, () -> handle.sendText("{}"));
      assertEquals("sdk.ws.IllegalState", failure.getCode());
    }
  }

  @Test
  void serverInitiatedCloseCompletesHandshakeAfterLogicalClose() throws Exception {
    ServerSocket serverSocket = enqueueUpgrade();
    WsConnection conn =
        new WsConnection(transport, transport.config().getWsBaseUrl(), "audio", null);
    WebSocket clientSocket = connectionResource(conn, "socket", WebSocket.class);
    Thread reader = connectionResource(conn, "reader", Thread.class);
    try {
      serverSocket.awaitOpen();
      TaskChannel handle = conn.attach("task-server-close");
      serverSocket.sendEvent("task-server-close", "task-started");
      assertEquals("task-started", handle.recv(RECV_TIMEOUT).getEvent());

      assertTrue(serverSocket.socket.get().close(1000, "server done"));

      TaskEvent closed = handle.recv(RECV_TIMEOUT);
      assertNotNull(closed);
      assertEquals(TaskEvent.Kind.CLOSED, closed.getKind());
      assertEquals(1000, closed.getCloseCode());
      assertEquals("server done", closed.getCloseReason());
      // Observing CLOSED ensures the demux reader has latched the logical closed state.
      SdkException failure = assertThrows(SdkException.class, () -> conn.attach("task-new"));
      assertEquals("sdk.ws.IllegalState", failure.getCode());

      conn.close();
      serverSocket.awaitClosed();
      awaitReaderStopped(reader);
      conn.close();
      assertNull(handle.recv(Duration.ZERO), "server close queued another terminal event");
    } finally {
      try {
        conn.close();
      } finally {
        // MockWebServer's server-side WebSocket has no Call; cancel only the client socket.
        clientSocket.cancel();
      }
    }
  }

  @Test
  void dedicatedSessionCloseWakesBlockedReceiverImmediately() throws Exception {
    ServerSocket serverSocket = enqueueUpgrade();
    WsSession session =
        new WsSession(transport, transport.config().getWsBaseUrl(), "task-close", "audio", null);
    try {
      serverSocket.awaitOpen();
      AtomicReference<TaskEvent> received = new AtomicReference<>();
      Thread receiver =
          new Thread(() -> received.set(session.recv(Duration.ofSeconds(30))), "ws-session-close");
      receiver.start();
      Thread.sleep(50);

      session.close();

      receiver.join(1000);
      assertTrue(!receiver.isAlive(), "close did not wake dedicated recv");
      assertEquals(TaskEvent.Kind.LOCAL_CLOSED, received.get().getKind());
    } finally {
      session.close();
    }
  }

  @Test
  void requestOptionsExposeBoundedSharedQueue() throws Exception {
    ServerSocket serverSocket = enqueueUpgrade();
    try (WsConnection conn =
        new WsConnection(
            transport,
            transport.config().getWsBaseUrl(),
            "audio",
            RequestOptions.builder().wsQueueCapacity(1).build())) {
      serverSocket.awaitOpen();
      TaskChannel handle = conn.attach("task-bounded");
      for (int i = 0; i < 100; i++) {
        serverSocket.sendEvent("task-bounded", "result-generated");
      }
      Thread.sleep(100);

      SdkException failure = assertThrows(SdkException.class, () -> drainUntilFailure(handle));
      assertEquals("sdk.ws.QueueCapacityExceeded", failure.getCode());
    }
  }
}
