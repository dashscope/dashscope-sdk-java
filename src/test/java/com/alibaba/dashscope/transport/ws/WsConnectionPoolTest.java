// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.transport.ws;

import static org.junit.jupiter.api.Assertions.*;

import com.alibaba.dashscope.ClientOptions;
import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.config.ConfigResolver;
import com.alibaba.dashscope.errors.PermissionDeniedException;
import com.alibaba.dashscope.transport.HttpTransport;
import java.lang.reflect.InvocationTargetException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import okhttp3.Dispatcher;
import okhttp3.OkHttpClient;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Real upgrade/close protocols; reflection lets the initial red run compile without the new API.
 */
class WsConnectionPoolTest {
  private static final Duration WAIT = Duration.ofSeconds(3);
  private MockWebServer server;
  private HttpTransport root;
  private final List<HttpTransport> roots = new ArrayList<>();

  @BeforeEach
  void setUp() throws Exception {
    server = new MockWebServer();
    server.start();
    root = transport(ClientOptions.builder().apiKey("test-key").build());
  }

  private HttpTransport transport(ClientOptions options) {
    HttpTransport t = new HttpTransport(ConfigResolver.resolve(options));
    roots.add(t);
    return t;
  }

  @AfterEach
  void tearDown() throws Exception {
    for (HttpTransport t : roots) t.close();
    server.shutdown();
  }

  private static Object invoke(Object target, String name, Class<?>[] types, Object... args) {
    try {
      return target.getClass().getMethod(name, types).invoke(target, args);
    } catch (InvocationTargetException e) {
      if (e.getCause() instanceof RuntimeException) throw (RuntimeException) e.getCause();
      throw new AssertionError(e.getCause());
    } catch (ReflectiveOperationException e) {
      throw new AssertionError("Required core API missing: " + name, e);
    }
  }

  private Object pool(HttpTransport t) {
    return invoke(t, "wsConnectionPool", new Class<?>[0]);
  }

  private TaskChannel acquire(HttpTransport t, String id, RequestOptions options, int capacity) {
    return acquire(t, server.url("/ws").toString(), "audio", id, options, capacity);
  }

  private TaskChannel acquire(
      HttpTransport t, String url, String module, String id, RequestOptions options, int capacity) {
    return (TaskChannel)
        invoke(
            pool(t),
            "acquire",
            new Class<?>[] {
              HttpTransport.class,
              String.class,
              String.class,
              RequestOptions.class,
              String.class,
              int.class,
              boolean.class,
              boolean.class
            },
            t,
            url,
            module,
            options,
            id,
            capacity,
            true,
            true);
  }

  private TaskChannel acquire(String id) {
    return acquire(root, id, RequestOptions.NONE, 0);
  }

  private static void open(TaskChannel c) {
    invoke(c, "awaitOpen", new Class<?>[] {Duration.class}, WAIT);
    assertNotNull(c.connectionInfo());
  }

  private static void release(TaskChannel c) {
    invoke(c, "release", new Class<?>[0]);
  }

  private static void cancel(TaskChannel c) {
    invoke(c, "cancel", new Class<?>[0]);
  }

  private static ClientOptions withClose(Consumer<Object> callback, OkHttpClient injected) {
    ClientOptions.Builder b = ClientOptions.builder().apiKey("test-key").httpClient(injected);
    invoke(b, "onClose", new Class<?>[] {Consumer.class}, callback);
    return b.build();
  }

  private Peer upgrade() {
    Peer p = new Peer();
    server.enqueue(new MockResponse().withWebSocketUpgrade(p));
    return p;
  }

  private static class Peer extends WebSocketListener {
    final CountDownLatch opened = new CountDownLatch(1);
    final CountDownLatch terminated = new CountDownLatch(1);
    volatile WebSocket socket;
    final LinkedBlockingQueue<String> texts = new LinkedBlockingQueue<>();
    final LinkedBlockingQueue<okio.ByteString> binary = new LinkedBlockingQueue<>();

    @Override
    public void onOpen(WebSocket s, Response response) {
      socket = s;
      opened.countDown();
    }

    @Override
    public void onMessage(WebSocket s, String text) {
      texts.offer(text);
    }

    @Override
    public void onMessage(WebSocket s, okio.ByteString bytes) {
      binary.offer(bytes);
    }

    @Override
    public void onClosing(WebSocket s, int code, String reason) {
      s.close(code, reason);
    }

    @Override
    public void onClosed(WebSocket s, int code, String reason) {
      terminated.countDown();
    }

    @Override
    public void onFailure(WebSocket s, Throwable t, Response response) {
      terminated.countDown();
    }

    void ready() throws Exception {
      assertTrue(opened.await(3, TimeUnit.SECONDS));
    }

    void event(String id, String event) {
      String error =
          TaskProtocol.TASK_FAILED.equals(event)
              ? ",\"error_code\":\"InvalidParameter\",\"error_message\":\"mock failure\""
              : "";
      assertTrue(
          socket.send(
              "{\"header\":{\"task_id\":\""
                  + id
                  + "\",\"event\":\""
                  + event
                  + "\""
                  + error
                  + "},\"payload\":{}}"));
    }

    void ended() throws Exception {
      assertTrue(terminated.await(3, TimeUnit.SECONDS));
    }
  }

  private void finish(Peer p, TaskChannel c) throws Exception {
    p.ready();
    String run =
        TaskProtocol.frame(
                TaskProtocol.RUN_TASK,
                c.taskId(),
                TaskProtocol.STREAMING_DUPLEX,
                TaskProtocol.newPayload("mock-model", "audio", "asr", "recognition"))
            .toString();
    c.sendText(run);
    assertEquals(run, p.texts.poll(3, TimeUnit.SECONDS));
    p.event(c.taskId(), TaskProtocol.TASK_STARTED);
    assertEquals(TaskProtocol.TASK_STARTED, c.recv(WAIT).getEvent());
    byte[] bytes = new byte[] {1, 2, 3};
    c.sendBinary(java.nio.ByteBuffer.wrap(bytes));
    assertArrayEquals(bytes, p.binary.poll(3, TimeUnit.SECONDS).toByteArray());
    p.socket.send(okio.ByteString.of(bytes));
    TaskEvent audio = c.recv(WAIT);
    assertEquals(TaskEvent.Kind.BINARY, audio.getKind());
    assertEquals(java.nio.ByteBuffer.wrap(bytes), audio.getBinary());
    String finish =
        TaskProtocol.finishTaskFrame(c.taskId(), TaskProtocol.STREAMING_DUPLEX, null).toString();
    c.sendText(finish);
    assertEquals(finish, p.texts.poll(3, TimeUnit.SECONDS));
    p.event(c.taskId(), TaskProtocol.TASK_FINISHED);
    assertEquals(TaskProtocol.TASK_FINISHED, c.recv(WAIT).getEvent());
  }

  @Test
  void sequentialReleaseReusesOneUpgradeWithDifferentTaskIds() throws Exception {
    Peer p = upgrade();
    TaskChannel first = acquire("one");
    open(first);
    finish(p, first);
    release(first);
    TaskChannel second = acquire("two");
    open(second);
    assertEquals(
        first.connectionInfo().getConnectionId(), second.connectionInfo().getConnectionId());
    assertEquals(1, server.getRequestCount());
    finish(p, second);
    release(second);
  }

  @Test
  void receiveTimeoutThenLateFinishedRequiresFreshPhysicalConnection() throws Exception {
    Peer p = upgrade();
    Peer replacement = upgrade();
    TaskChannel first = acquire("same");
    open(first);
    p.ready();
    assertNull(first.recv(Duration.ofMillis(25)), "low-level receive remains nullable on timeout");
    p.event("same", TaskProtocol.TASK_FINISHED);
    assertEquals(TaskProtocol.TASK_FINISHED, first.recv(WAIT).getEvent());
    release(first);
    TaskChannel second = acquire("same");
    open(second);
    assertNotEquals(
        first.connectionInfo().getConnectionId(),
        second.connectionInfo().getConnectionId(),
        "a late terminal cannot clear receive-timeout uncertainty");
    p.ended();
    finish(replacement, second);
    release(second);
  }

  private static Object field(Object target, String name) throws ReflectiveOperationException {
    java.lang.reflect.Field field = target.getClass().getDeclaredField(name);
    field.setAccessible(true);
    return field.get(target);
  }

  /** Stops a real binary item after take removed it, without changing ingress or routing. */
  private static final class DequeuedBinaryQueue extends LinkedBlockingQueue<Object> {
    final CountDownLatch taking = new CountDownLatch(1);
    final CountDownLatch dequeued = new CountDownLatch(1);
    final CountDownLatch proceed = new CountDownLatch(1);
    private boolean armed = true;

    @Override
    public Object take() throws InterruptedException {
      taking.countDown();
      Object item = super.take();
      try {
        if (armed && field(item, "binary") != null) {
          armed = false;
          dequeued.countDown();
          // Retirement interrupts the reader. Keep the dequeued frame gated until the test has
          // attempted the next borrow, so an interrupt cannot accidentally hide the routing race.
          boolean interrupted = false;
          long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
          try {
            while (proceed.getCount() != 0) {
              long remaining = deadline - System.nanoTime();
              if (remaining <= 0) throw new AssertionError("dequeued binary gate timed out");
              try {
                if (!proceed.await(remaining, TimeUnit.NANOSECONDS)) {
                  throw new AssertionError("dequeued binary gate timed out");
                }
              } catch (InterruptedException e) {
                interrupted = true;
              }
            }
          } finally {
            if (interrupted) Thread.currentThread().interrupt();
          }
        }
      } catch (ReflectiveOperationException e) {
        throw new AssertionError(e);
      }
      return item;
    }
  }

  @Test
  void dequeuedTrailingBinaryCannotReachNextLeaseWithSameTaskId() throws Exception {
    Peer p = upgrade();
    Peer replacement = upgrade();
    TaskChannel first = acquire("same");
    open(first);
    p.ready();
    WsConnection connection = (WsConnection) field(first, "connection");
    DequeuedBinaryQueue queue = new DequeuedBinaryQueue();
    java.lang.reflect.Field rawQueue = WsConnection.class.getDeclaredField("rawQueue");
    rawQueue.setAccessible(true);
    try {
      // Fence the reader at real task publication, so replacing the raw queue cannot leave it
      // blocked in the original queue's take(). Ingress and all frame contents stay untouched.
      synchronized (field(field(first, "handle"), "inbox")) {
        p.event("same", TaskProtocol.TASK_STARTED);
        Thread reader = (Thread) field(connection, "reader");
        long deadline = System.nanoTime() + WAIT.toNanos();
        boolean publishing = false;
        while (System.nanoTime() < deadline) {
          java.lang.management.ThreadInfo info =
              java.lang.management.ManagementFactory.getThreadMXBean()
                  .getThreadInfo(reader.getId());
          if (info != null && info.getLockOwnerId() == Thread.currentThread().getId()) {
            publishing = true;
            break;
          }
          Thread.yield();
        }
        assertTrue(publishing, "reader did not reach real task publication");
        synchronized (field(connection, "rawQueueLock")) {
          rawQueue.set(connection, queue);
        }
      }
      assertEquals(TaskProtocol.TASK_STARTED, first.recv(WAIT).getEvent());
      assertTrue(queue.taking.await(3, TimeUnit.SECONDS));
      p.event("same", TaskProtocol.TASK_FINISHED);
      assertTrue(p.socket.send(okio.ByteString.of(new byte[] {91, 92, 93})));
      assertTrue(queue.dequeued.await(3, TimeUnit.SECONDS), "real binary was not dequeued");
      assertTrue(queue.isEmpty(), "the paused frame must no longer be queued");
      assertEquals(TaskProtocol.TASK_FINISHED, first.recv(WAIT).getEvent());
      java.util.concurrent.CompletableFuture.runAsync(() -> release(first))
          .get(3, TimeUnit.SECONDS);
      TaskChannel second = acquire("same");
      open(second);
      Peer current =
          first.connectionInfo().getConnectionId().equals(second.connectionInfo().getConnectionId())
              ? p
              : replacement;
      current.ready();
      current.event("same", TaskProtocol.TASK_STARTED);
      queue.proceed.countDown();
      TaskEvent next = second.recv(WAIT);
      assertNotNull(next);
      assertEquals(
          TaskEvent.Kind.TEXT, next.getKind(), "old dequeued bytes reached the next lease");
      assertEquals(TaskProtocol.TASK_STARTED, next.getEvent());
      assertNotEquals(
          first.connectionInfo().getConnectionId(),
          second.connectionInfo().getConnectionId(),
          "an unrouted frame must exclude the old physical socket from reuse");
      current.event("same", TaskProtocol.TASK_FINISHED);
      assertEquals(TaskProtocol.TASK_FINISHED, second.recv(WAIT).getEvent());
      release(second);
    } finally {
      queue.proceed.countDown();
    }
  }

  @Test
  void simultaneousLeasesUseDifferentPhysicalSockets() throws Exception {
    upgrade();
    upgrade();
    TaskChannel a = acquire("one");
    TaskChannel b = acquire("two");
    open(a);
    open(b);
    assertNotEquals(a.connectionInfo().getConnectionId(), b.connectionInfo().getConnectionId());
    assertEquals(2, server.getRequestCount());
  }

  @Test
  void releaseWithoutTerminalConsumptionClosesInsteadOfReusing() throws Exception {
    Peer p = upgrade();
    upgrade();
    TaskChannel a = acquire("one");
    open(a);
    p.ready();
    p.event("one", TaskProtocol.TASK_FINISHED);
    long deadline = System.nanoTime() + WAIT.toNanos();
    while (!a.isTerminalReceived() && System.nanoTime() < deadline) Thread.yield();
    assertTrue(a.isTerminalReceived());
    release(a);
    p.ended();
    TaskChannel b = acquire("two");
    open(b);
    assertNotEquals(a.connectionInfo().getConnectionId(), b.connectionInfo().getConnectionId());
  }

  @Test
  void taskFailedPermanentlyInvalidates() throws Exception {
    Peer p = upgrade();
    upgrade();
    TaskChannel a = acquire("one");
    open(a);
    p.ready();
    p.event("one", TaskProtocol.TASK_FAILED);
    assertEquals(TaskProtocol.TASK_FAILED, a.recv(WAIT).getEvent());
    release(a);
    p.ended();
    TaskChannel b = acquire("two");
    open(b);
    assertNotEquals(a.connectionInfo().getConnectionId(), b.connectionInfo().getConnectionId());
  }

  @Test
  void malformedTextInvalidates() throws Exception {
    Peer p = upgrade();
    upgrade();
    TaskChannel a = acquire("one");
    open(a);
    p.ready();
    p.socket.send("not json");
    assertThrows(RuntimeException.class, () -> a.recv(WAIT));
    release(a);
    p.ended();
    TaskChannel b = acquire("two");
    open(b);
    assertNotEquals(a.connectionInfo().getConnectionId(), b.connectionInfo().getConnectionId());
  }

  @Test
  void textErrorEvenOnFinishedInvalidates() throws Exception {
    Peer p = upgrade();
    upgrade();
    TaskChannel a = acquire("one");
    open(a);
    p.ready();
    p.socket.send(
        "{\"header\":{\"task_id\":\"one\",\"event\":\"task-finished\",\"error_code\":\"InvalidParameter\"},\"payload\":{}}");
    assertEquals(TaskProtocol.TASK_FINISHED, a.recv(WAIT).getEvent());
    release(a);
    TaskChannel b = acquire("two");
    open(b);
    assertNotEquals(a.connectionInfo().getConnectionId(), b.connectionInfo().getConnectionId());
  }

  @Test
  void currentClosePhysicallyCloses() throws Exception {
    Peer p = upgrade();
    upgrade();
    TaskChannel a = acquire("one");
    open(a);
    p.ready();
    a.close();
    p.ended();
    TaskChannel b = acquire("two");
    open(b);
    assertNotEquals(a.connectionInfo().getConnectionId(), b.connectionInfo().getConnectionId());
  }

  @Test
  void currentCancelAbortsAndWakesReceiver() throws Exception {
    Peer p = upgrade();
    upgrade();
    TaskChannel a = acquire("one");
    open(a);
    p.ready();
    java.util.concurrent.CompletableFuture<TaskEvent> waiting =
        java.util.concurrent.CompletableFuture.supplyAsync(() -> a.recv(Duration.ofSeconds(30)));
    cancel(a);
    assertEquals(TaskEvent.Kind.LOCAL_CLOSED, waiting.get(2, TimeUnit.SECONDS).getKind());
    p.ended();
    TaskChannel b = acquire("two");
    open(b);
    assertNotEquals(a.connectionInfo().getConnectionId(), b.connectionInfo().getConnectionId());
  }

  @Test
  void staleLeaseOperationsCannotAffectNextBorrowerEvenWithSameTaskId() throws Exception {
    Peer p = upgrade();
    TaskChannel a = acquire("same");
    open(a);
    finish(p, a);
    release(a);
    TaskChannel b = acquire("same");
    open(b);
    a.close();
    cancel(a);
    release(a);
    assertThrows(RuntimeException.class, () -> a.sendText("{}"));
    assertThrows(
        RuntimeException.class, () -> a.sendBinary(java.nio.ByteBuffer.wrap(new byte[] {1})));
    finish(p, b);
    release(b);
    assertEquals(1, server.getRequestCount());
  }

  @Test
  void idlePeerCloseIsNotReusable() throws Exception {
    Peer p = upgrade();
    upgrade();
    TaskChannel a = acquire("one");
    open(a);
    finish(p, a);
    release(a);
    p.socket.close(1000, "peer");
    p.ended();
    TaskChannel b = acquire("two");
    open(b);
    assertNotEquals(a.connectionInfo().getConnectionId(), b.connectionInfo().getConnectionId());
  }

  @Test
  void idleExpiryOccursWithoutAnotherBorrow() throws Exception {
    Peer p = upgrade();
    TaskChannel a = acquire("one");
    open(a);
    finish(p, a);
    release(a);
    assertTrue(
        p.terminated.await(root.config().getKeepAlive().toMillis() + 2500, TimeUnit.MILLISECONDS),
        "expiry must run automatically, without a subsequent acquire");
  }

  @Test
  void derivedBranchesShareRootPoolAndCloseDoesNotOwnIt() throws Exception {
    HttpTransport a = root.derive(root.config());
    OkHttpClient injected = new OkHttpClient();
    HttpTransport b =
        a.derive(
            ConfigResolver.resolve(
                ClientOptions.builder().apiKey("test-key").httpClient(injected).build()));
    assertSame(pool(root), pool(a));
    assertSame(pool(root), pool(b));
    Peer p = upgrade();
    TaskChannel c = acquire(a, "one", RequestOptions.NONE, 0);
    open(c);
    a.close();
    b.close();
    finish(p, c);
    release(c);
    root.close();
    p.ended();
    assertFalse(injected.dispatcher().executorService().isShutdown());
    assertThrows(RuntimeException.class, () -> acquire(b, "two", RequestOptions.NONE, 0));
    injected.dispatcher().executorService().shutdown();
    injected.connectionPool().evictAll();
  }

  @Test
  void injectedRootStillOwnsSocketsButNotHttpClient() throws Exception {
    OkHttpClient injected = new OkHttpClient();
    HttpTransport owner =
        transport(ClientOptions.builder().apiKey("test-key").httpClient(injected).build());
    Peer p = upgrade();
    TaskChannel c = acquire(owner, "one", RequestOptions.NONE, 0);
    open(c);
    p.ready();
    owner.close();
    p.ended();
    assertFalse(injected.dispatcher().executorService().isShutdown());
    assertThrows(RuntimeException.class, () -> acquire(owner, "two", RequestOptions.NONE, 0));
    injected.dispatcher().executorService().shutdown();
    injected.connectionPool().evictAll();
  }

  @Test
  void handshakeAndTaskCallbacksAreNotPoolPartitionKeys() throws Exception {
    AtomicInteger first = new AtomicInteger();
    AtomicInteger second = new AtomicInteger();
    CountDownLatch notified = new CountDownLatch(1);
    Peer p = upgrade();
    TaskChannel a =
        acquire(
            root,
            "one",
            RequestOptions.builder()
                .onConnected(
                    i -> {
                      first.incrementAndGet();
                      notified.countDown();
                    })
                .build(),
            0);
    open(a);
    finish(p, a);
    release(a);
    assertTrue(notified.await(3, TimeUnit.SECONDS));
    TaskChannel b =
        acquire(
            root,
            "two",
            RequestOptions.builder().onConnected(i -> second.incrementAndGet()).build(),
            0);
    open(b);
    finish(p, b);
    release(b);
    assertEquals(1, first.get());
    assertEquals(0, second.get());
    assertEquals(1, server.getRequestCount());
  }

  @Test
  void authenticationHeadersAndCapacityPartition() throws Exception {
    Peer p = upgrade();
    TaskChannel base = acquire("base");
    open(base);
    finish(p, base);
    release(base);
    upgrade();
    upgrade();
    upgrade();
    TaskChannel key = acquire(root, "key", RequestOptions.builder().apiKey("other-key").build(), 0);
    open(key);
    TaskChannel header =
        acquire(root, "header", RequestOptions.builder().header("X-Test", "other").build(), 0);
    open(header);
    TaskChannel capacity = acquire(root, "capacity", RequestOptions.NONE, 4);
    open(capacity);
    assertNotEquals(
        base.connectionInfo().getConnectionId(), key.connectionInfo().getConnectionId());
    assertNotEquals(
        base.connectionInfo().getConnectionId(), header.connectionInfo().getConnectionId());
    assertNotEquals(
        base.connectionInfo().getConnectionId(), capacity.connectionInfo().getConnectionId());
  }

  @Test
  void realCloseCallbackExactlyOnceAndNoneOnRelease() throws Exception {
    LinkedBlockingQueue<Object> notices = new LinkedBlockingQueue<>();
    HttpTransport owner = transport(withClose(notices::offer, null));
    Peer p = upgrade();
    TaskChannel a = acquire(owner, "one", RequestOptions.NONE, 0);
    open(a);
    finish(p, a);
    release(a);
    assertNull(notices.poll(150, TimeUnit.MILLISECONDS));
    TaskChannel b = acquire(owner, "two", RequestOptions.NONE, 0);
    open(b);
    b.close();
    p.ended();
    Object info = notices.poll(3, TimeUnit.SECONDS);
    assertNotNull(info);
    assertEquals(Boolean.TRUE, invoke(info, "isClean", new Class<?>[0]));
    assertEquals(1000, invoke(info, "getCode", new Class<?>[0]));
    assertEquals("bye", invoke(info, "getReason", new Class<?>[0]));
    assertNull(invoke(info, "getFailure", new Class<?>[0]));
    assertSame(a.connectionInfo(), invoke(info, "getConnectionInfo", new Class<?>[0]));
    assertNull(notices.poll(150, TimeUnit.MILLISECONDS));
  }

  @Test
  void abnormalFailureCallbackHasSnapshotAndMappedFailure() throws Exception {
    LinkedBlockingQueue<Object> notices = new LinkedBlockingQueue<>();
    HttpTransport owner = transport(withClose(notices::offer, null));
    Peer p = upgrade();
    TaskChannel a = acquire(owner, "one", RequestOptions.NONE, 0);
    open(a);
    p.ready();
    cancel(a);
    Object info = notices.poll(3, TimeUnit.SECONDS);
    assertNotNull(info);
    assertEquals(Boolean.FALSE, invoke(info, "isClean", new Class<?>[0]));
    assertNull(invoke(info, "getCode", new Class<?>[0]));
    assertNotNull(invoke(info, "getFailure", new Class<?>[0]));
    assertSame(a.connectionInfo(), invoke(info, "getConnectionInfo", new Class<?>[0]));
    assertNull(notices.poll(150, TimeUnit.MILLISECONDS));
  }

  @Test
  void failedHandshakeHasNoPhysicalCloseCallback() throws Exception {
    assertRejectedHandshakeDoesNotNotifyClose(null);
  }

  @Test
  void handshakeFailureBeforeLeasePublicationPreservesHttpError() throws Exception {
    ThreadPoolExecutor executor =
        new ThreadPoolExecutor(0, 1, 1, TimeUnit.SECONDS, new SynchronousQueue<>()) {
          @Override
          public void execute(Runnable command) {
            // Deliver the 403 before acquire can register the lease.
            command.run();
          }
        };
    OkHttpClient injected = new OkHttpClient.Builder().dispatcher(new Dispatcher(executor)).build();
    try {
      assertRejectedHandshakeDoesNotNotifyClose(injected);
    } finally {
      executor.shutdown();
      injected.connectionPool().evictAll();
    }
  }

  private void assertRejectedHandshakeDoesNotNotifyClose(OkHttpClient injected)
      throws InterruptedException {
    LinkedBlockingQueue<Object> notices = new LinkedBlockingQueue<>();
    HttpTransport owner = transport(withClose(notices::offer, injected));
    server.enqueue(new MockResponse().setResponseCode(403).setHeader("X-Request-Id", "ws-denied"));
    PermissionDeniedException failure =
        assertThrows(
            PermissionDeniedException.class,
            () -> {
              try (TaskChannel channel = acquire(owner, "one", RequestOptions.NONE, 0)) {
                open(channel);
              }
            });
    assertEquals(403, failure.getStatusCode());
    assertEquals("ws-denied", failure.getRequestId());
    assertNull(notices.poll(200, TimeUnit.MILLISECONDS));
  }

  @Test
  void closeDuringHandshakeWakesOpenWaiterAndRejectsFurtherAcquire() throws Exception {
    server.enqueue(
        new MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.NO_RESPONSE));
    TaskChannel a = acquire("one");
    assertNotNull(server.takeRequest(3, TimeUnit.SECONDS));
    java.util.concurrent.CompletableFuture<Void> waiting =
        java.util.concurrent.CompletableFuture.runAsync(() -> open(a));
    root.close();
    assertThrows(
        java.util.concurrent.ExecutionException.class, () -> waiting.get(2, TimeUnit.SECONDS));
    assertThrows(RuntimeException.class, () -> acquire("two"));
  }

  @Test
  void closeRacingUnpublishedCreationDoesNotBlockAndCancelsIt() throws Exception {
    CountDownLatch creating = new CountDownLatch(1);
    CountDownLatch proceed = new CountDownLatch(1);
    java.util.concurrent.ThreadPoolExecutor executor =
        new java.util.concurrent.ThreadPoolExecutor(
            0, 2, 1, TimeUnit.SECONDS, new java.util.concurrent.SynchronousQueue<Runnable>()) {
          @Override
          public void execute(Runnable command) {
            creating.countDown();
            try {
              if (!proceed.await(5, TimeUnit.SECONDS))
                throw new AssertionError("creation gate timed out");
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
              throw new AssertionError(e);
            }
            super.execute(command);
          }
        };
    OkHttpClient injected =
        new OkHttpClient.Builder().dispatcher(new okhttp3.Dispatcher(executor)).build();
    HttpTransport owner =
        transport(ClientOptions.builder().apiKey("test-key").httpClient(injected).build());
    upgrade();
    java.util.concurrent.CompletableFuture<TaskChannel> borrow =
        java.util.concurrent.CompletableFuture.supplyAsync(
            () -> acquire(owner, "one", RequestOptions.NONE, 0));
    try {
      assertTrue(creating.await(3, TimeUnit.SECONDS));
      java.util.concurrent.CompletableFuture.runAsync(owner::close).get(2, TimeUnit.SECONDS);
      proceed.countDown();
      assertThrows(
          java.util.concurrent.ExecutionException.class, () -> borrow.get(3, TimeUnit.SECONDS));
      assertThrows(RuntimeException.class, () -> acquire(owner, "two", RequestOptions.NONE, 0));
    } finally {
      proceed.countDown();
      executor.shutdown();
      injected.connectionPool().evictAll();
    }
  }

  @Test
  void workspaceEndpointModulePingHttpAndCloseCallbackPartition() throws Exception {
    Peer p = upgrade();
    TaskChannel a = acquire("base");
    open(a);
    finish(p, a);
    release(a);
    String id = a.connectionInfo().getConnectionId();
    upgrade();
    TaskChannel workspace =
        acquire(root, "workspace", RequestOptions.builder().workspace("other").build(), 0);
    open(workspace);
    upgrade();
    TaskChannel endpoint =
        acquire(root, server.url("/other").toString(), "audio", "endpoint", RequestOptions.NONE, 0);
    open(endpoint);
    upgrade();
    TaskChannel module =
        acquire(root, server.url("/ws").toString(), "tingwu", "module", RequestOptions.NONE, 0);
    open(module);
    HttpTransport pingTransport =
        root.derive(
            ConfigResolver.resolve(
                ClientOptions.builder()
                    .apiKey("test-key")
                    .wsPingInterval(Duration.ofSeconds(30))
                    .build()));
    upgrade();
    TaskChannel ping = acquire(pingTransport, "ping", RequestOptions.NONE, 0);
    open(ping);
    OkHttpClient injected = new OkHttpClient();
    HttpTransport httpTransport =
        root.derive(
            ConfigResolver.resolve(
                ClientOptions.builder().apiKey("test-key").httpClient(injected).build()));
    upgrade();
    TaskChannel http = acquire(httpTransport, "http", RequestOptions.NONE, 0);
    open(http);
    HttpTransport callbackTransport = root.derive(ConfigResolver.resolve(withClose(i -> {}, null)));
    upgrade();
    TaskChannel callback = acquire(callbackTransport, "callback", RequestOptions.NONE, 0);
    open(callback);
    for (TaskChannel c : new TaskChannel[] {workspace, endpoint, module, ping, http, callback}) {
      assertNotEquals(id, c.connectionInfo().getConnectionId());
      c.close();
    }
    TaskChannel reused = acquire("again");
    open(reused);
    assertEquals(id, reused.connectionInfo().getConnectionId());
    injected.dispatcher().executorService().shutdown();
    injected.connectionPool().evictAll();
  }

  @Test
  void ownerIdleBoundEvictsOldestAndSchedulerStopsOnClose() throws Exception {
    com.alibaba.dashscope.config.ResolvedConfig config =
        ConfigResolver.resolve(ClientOptions.builder().apiKey("test-key").build());
    java.lang.reflect.Field bound = config.getClass().getDeclaredField("maxIdleConnections");
    bound.setAccessible(true);
    bound.setInt(config, 1);
    HttpTransport owner = new HttpTransport(config);
    roots.add(owner);
    Peer first = upgrade();
    Peer second = upgrade();
    TaskChannel a = acquire(owner, "one", RequestOptions.NONE, 0);
    open(a);
    TaskChannel b = acquire(owner, "two", RequestOptions.NONE, 0);
    open(b);
    finish(first, a);
    finish(second, b);
    release(a);
    release(b);
    first.ended();
    Object pool = pool(owner);
    java.lang.reflect.Field field = pool.getClass().getDeclaredField("expiry");
    field.setAccessible(true);
    java.util.concurrent.ScheduledExecutorService scheduler =
        (java.util.concurrent.ScheduledExecutorService) field.get(pool);
    assertNotNull(scheduler);
    owner.close();
    second.ended();
    assertTrue(scheduler.isShutdown());
  }

  @Test
  void callbackSerializationExceptionsAndNoNotificationOnClosingAlone() throws Exception {
    LinkedBlockingQueue<Object> notices = new LinkedBlockingQueue<>();
    CountDownLatch callbackEntered = new CountDownLatch(1);
    CountDownLatch callbackExit = new CountDownLatch(1);
    HttpTransport owner = transport(withClose(notices::offer, null));
    Peer p = upgrade();
    RequestOptions opts =
        RequestOptions.builder()
            .onConnected(
                i -> {
                  callbackEntered.countDown();
                  try {
                    assertTrue(callbackExit.await(3, TimeUnit.SECONDS));
                  } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(e);
                  }
                  throw new IllegalStateException("application callback failure");
                })
            .build();
    TaskChannel a = acquire(owner, "one", opts, 0);
    open(a);
    p.ready();
    assertTrue(callbackEntered.await(3, TimeUnit.SECONDS));
    a.close();
    p.ended();
    assertNull(notices.poll(100, TimeUnit.MILLISECONDS));
    callbackExit.countDown();
    assertNotNull(notices.poll(3, TimeUnit.SECONDS));
    assertNull(notices.poll(100, TimeUnit.MILLISECONDS));
    WsCallbacks callbacks = new WsCallbacks(RequestOptions.NONE, notices::offer);
    try (Response response =
        new Response.Builder()
            .request(new okhttp3.Request.Builder().url(server.url("/ws")).build())
            .protocol(okhttp3.Protocol.HTTP_1_1)
            .code(101)
            .message("upgrade")
            .body(okhttp3.ResponseBody.create(new byte[0], null))
            .build()) {
      callbacks.connected(response);
      callbacks.closing(1000, "closing only");
      assertNull(notices.poll(100, TimeUnit.MILLISECONDS));
      callbacks.failed(new IllegalStateException("mapped failure"));
      Object info = notices.poll(3, TimeUnit.SECONDS);
      assertNotNull(info);
      assertEquals(1000, invoke(info, "getCode", new Class<?>[0]));
      assertEquals(Boolean.FALSE, invoke(info, "isClean", new Class<?>[0]));
    }
  }

  @Test
  void dedicatedSessionReleaseAndCancelDeliverRealTermination() throws Exception {
    LinkedBlockingQueue<Object> notices = new LinkedBlockingQueue<>();
    HttpTransport owner = transport(withClose(notices::offer, null));
    Peer p = upgrade();
    TaskChannel a =
        new WsSession(owner, server.url("/ws").toString(), "one", "audio", RequestOptions.NONE);
    release(a);
    p.ended();
    Object clean = notices.poll(3, TimeUnit.SECONDS);
    assertNotNull(clean);
    assertEquals(Boolean.TRUE, invoke(clean, "isClean", new Class<?>[0]));
    Peer q = upgrade();
    TaskChannel b =
        WsSession.openAsync(
            owner, server.url("/ws").toString(), "two", "audio", RequestOptions.NONE);
    open(b);
    q.ready();
    cancel(b);
    assertEquals(TaskEvent.Kind.LOCAL_CLOSED, b.recv(WAIT).getKind());
    Object abnormal = notices.poll(3, TimeUnit.SECONDS);
    assertNotNull(abnormal);
    assertEquals(Boolean.FALSE, invoke(abnormal, "isClean", new Class<?>[0]));
  }

  @Test
  void localCloseRequestAloneDoesNotNotifyUntilPeerAcknowledges() throws Exception {
    LinkedBlockingQueue<Object> notices = new LinkedBlockingQueue<>();
    HttpTransport owner = transport(withClose(notices::offer, null));
    CountDownLatch closing = new CountDownLatch(1);
    Peer p =
        new Peer() {
          @Override
          public void onClosing(WebSocket socket, int code, String reason) {
            closing.countDown();
          }
        };
    server.enqueue(new MockResponse().withWebSocketUpgrade(p));
    TaskChannel a = acquire(owner, "one", RequestOptions.NONE, 0);
    open(a);
    p.ready();
    a.close();
    assertTrue(closing.await(3, TimeUnit.SECONDS));
    assertNull(notices.poll(150, TimeUnit.MILLISECONDS));
    Object pool = pool(owner);
    java.lang.reflect.Field sockets = pool.getClass().getDeclaredField("ownedSockets");
    sockets.setAccessible(true);
    java.lang.reflect.Field lock = pool.getClass().getDeclaredField("lock");
    lock.setAccessible(true);
    synchronized (lock.get(pool)) {
      assertEquals(
          1,
          ((java.util.Set<?>) sockets.get(pool)).size(),
          "retiring physical sockets remain owned until actual termination");
    }
    owner.close();
    p.socket.close(1000, "acknowledged");
    p.ended();
    Object info = notices.poll(3, TimeUnit.SECONDS);
    assertNotNull(info);
    assertEquals("acknowledged", invoke(info, "getReason", new Class<?>[0]));
    assertEquals(Boolean.TRUE, invoke(info, "isClean", new Class<?>[0]));
  }

  @Test
  void pendingOldOpenWaiterMakesReleaseNonReusable() throws Exception {
    Peer p = upgrade();
    upgrade();
    TaskChannel a = acquire("one");
    open(a);
    java.lang.reflect.Field connectionField = a.getClass().getDeclaredField("connection");
    connectionField.setAccessible(true);
    WsConnection connection = (WsConnection) connectionField.get(a);
    java.lang.reflect.Field latchField = WsConnection.class.getDeclaredField("openLatch");
    latchField.setAccessible(true);
    latchField.set(connection, new CountDownLatch(1));
    java.util.concurrent.CompletableFuture<Void> oldWaiter =
        java.util.concurrent.CompletableFuture.runAsync(() -> open(a));
    java.lang.reflect.Field count = a.getClass().getDeclaredField("openWaiters");
    count.setAccessible(true);
    long deadline = System.nanoTime() + WAIT.toNanos();
    while (System.nanoTime() < deadline) {
      synchronized (a) {
        if (count.getInt(a) > 0) break;
      }
      Thread.yield();
    }
    synchronized (a) {
      assertTrue(count.getInt(a) > 0);
    }
    finish(p, a);
    release(a);
    assertThrows(
        java.util.concurrent.ExecutionException.class, () -> oldWaiter.get(3, TimeUnit.SECONDS));
    TaskChannel b = acquire("two");
    open(b);
    assertNotEquals(a.connectionInfo().getConnectionId(), b.connectionInfo().getConnectionId());
  }

  @Test
  void concurrentCloseAndReleaseCannotCloseLaterBorrower() throws Exception {
    Peer p = upgrade();
    Peer replacement = upgrade();
    TaskChannel a = acquire("same");
    open(a);
    finish(p, a);
    CountDownLatch gate = new CountDownLatch(1);
    java.util.concurrent.CompletableFuture<Void> returning =
        java.util.concurrent.CompletableFuture.runAsync(
            () -> {
              try {
                gate.await();
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
              }
              release(a);
            });
    java.util.concurrent.CompletableFuture<Void> closing =
        java.util.concurrent.CompletableFuture.runAsync(
            () -> {
              try {
                gate.await();
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
              }
              a.close();
            });
    gate.countDown();
    returning.get(3, TimeUnit.SECONDS);
    closing.get(3, TimeUnit.SECONDS);
    TaskChannel b = acquire("same");
    open(b);
    cancel(a);
    a.close();
    release(a);
    Peer current =
        a.connectionInfo().getConnectionId().equals(b.connectionInfo().getConnectionId())
            ? p
            : replacement;
    finish(current, b);
    release(b);
  }

  @Test
  void equivalentHeaderCasingAndTimeoutDerivedClientReuse() throws Exception {
    Peer p = upgrade();
    RequestOptions first = RequestOptions.builder().header("X-Custom", "value").build();
    TaskChannel a = acquire(root, "one", first, 0);
    open(a);
    finish(p, a);
    release(a);
    HttpTransport derived =
        root.derive(
            ConfigResolver.resolve(
                ClientOptions.builder().apiKey("test-key").timeout(Duration.ofSeconds(7)).build()));
    TaskChannel b =
        acquire(
            derived,
            "two",
            RequestOptions.builder()
                .header("x-custom", "value")
                .timeout(Duration.ofSeconds(1))
                .build(),
            0);
    open(b);
    assertEquals(a.connectionInfo().getConnectionId(), b.connectionInfo().getConnectionId());
    finish(p, b);
    release(b);
    assertEquals(1, server.getRequestCount());
  }

  @Test
  void acquireClaimsBinaryLanesAccordingToFlagsBeforeFirstSend() throws Exception {
    upgrade();
    upgrade();
    TaskChannel claimed = acquire("claimed");
    open(claimed);
    TaskChannel unclaimed =
        (TaskChannel)
            invoke(
                pool(root),
                "acquire",
                new Class<?>[] {
                  HttpTransport.class,
                  String.class,
                  String.class,
                  RequestOptions.class,
                  String.class,
                  int.class,
                  boolean.class,
                  boolean.class
                },
                root,
                server.url("/ws").toString(),
                "audio",
                RequestOptions.NONE,
                "unclaimed",
                0,
                false,
                false);
    open(unclaimed);
    for (TaskChannel channel : new TaskChannel[] {claimed, unclaimed}) {
      java.lang.reflect.Field connectionField = channel.getClass().getDeclaredField("connection");
      connectionField.setAccessible(true);
      Object connection = connectionField.get(channel);
      for (String lane : new String[] {"uplinkOwner", "downlinkOwner"}) {
        java.lang.reflect.Field field = WsConnection.class.getDeclaredField(lane);
        field.setAccessible(true);
        Object owner =
            ((java.util.concurrent.atomic.AtomicReference<?>) field.get(connection)).get();
        assertEquals(channel == claimed ? "claimed" : null, owner);
      }
    }
  }

  @Test
  void clientCallbackBuilderToBuilderAndMerge() {
    Consumer<Object> first = i -> {};
    Consumer<Object> second = i -> {};
    ClientOptions options = withClose(first, null);
    assertSame(first, invoke(options.toBuilder().build(), "getOnClose", new Class<?>[0]));
    DashScopeClient.Builder b = DashScopeClient.builder().apiKey("test-key");
    invoke(b, "onClose", new Class<?>[] {Consumer.class}, first);
    try (DashScopeClient client = b.build();
        DashScopeClient derived = client.withOptions(withClose(second, null))) {
      assertSame(first, invoke(client.config(), "getOnClose", new Class<?>[0]));
      assertSame(second, invoke(derived.config(), "getOnClose", new Class<?>[0]));
    }
  }
}
