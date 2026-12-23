// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.transport.ws;

import static org.junit.jupiter.api.Assertions.*;

import com.alibaba.dashscope.ClientOptions;
import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.config.ConfigResolver;
import com.alibaba.dashscope.errors.PermissionDeniedException;
import com.alibaba.dashscope.transport.HttpTransport;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.Protocol;
import okhttp3.Request;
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
class ListenerDeliveryWsTest {
  private static final Duration WAIT = Duration.ofSeconds(3);
  private MockWebServer server;
  private HttpTransport transport;
  private final List<ListenerDelivery> deliveries = new CopyOnWriteArrayList<>();

  @BeforeEach
  void setUp() throws Exception {
    server = new MockWebServer();
    server.start();
    transport =
        new HttpTransport(
            ConfigResolver.resolve(ClientOptions.builder().apiKey("test-key").build()));
  }

  @AfterEach
  void tearDown() throws Exception {
    try {
      for (ListenerDelivery delivery : deliveries) {
        delivery.cancel();
        assertTrue(delivery.awaitCompletion(WAIT), "listener worker leaked");
      }
    } finally {
      transport.close();
      server.shutdown();
    }
  }

  private String endpoint() {
    return server
        .url("/ws?token=must-not-leak")
        .newBuilder()
        .username("secret-user")
        .password("secret-password")
        .fragment("secret-fragment")
        .build()
        .toString();
  }

  private static final class Peer extends WebSocketListener {
    final CountDownLatch closed = new CountDownLatch(1);

    @Override
    public void onMessage(WebSocket socket, String taskId) {
      socket.send(
          "{\"header\":{\"task_id\":\""
              + taskId
              + "\",\"event\":\"result-generated\"},\"payload\":{\"output\":{},\"usage\":{}}}");
    }

    @Override
    public void onClosing(WebSocket socket, int code, String reason) {
      socket.close(code, reason);
    }

    @Override
    public void onClosed(WebSocket socket, int code, String reason) {
      closed.countDown();
    }
  }

  private Peer upgrade() {
    Peer peer = new Peer();
    server.enqueue(
        new MockResponse()
            .withWebSocketUpgrade(peer)
            .setHeader("x-request-id", "physical-upgrade"));
    return peer;
  }

  @Test
  void callbacksExposeOnlyOneSanitizedHandshakeSnapshotWithoutChangingLifecycleDelivery()
      throws Exception {
    LinkedBlockingQueue<WsConnectionInfo> notifications = new LinkedBlockingQueue<>();
    WsCallbacks callbacks =
        new WsCallbacks(RequestOptions.builder().onConnected(notifications::add).build());
    assertNull(callbacks.getConnectionInfo());
    Response response =
        new Response.Builder()
            .request(
                new Request.Builder()
                    .url("https://user:password@example.com/audio?token=secret#secret")
                    .build())
            .protocol(Protocol.HTTP_1_1)
            .code(101)
            .message("Switching Protocols")
            .header("x-request-id", "first-upgrade")
            .build();
    callbacks.connected(response);
    WsConnectionInfo metadata = callbacks.getConnectionInfo();
    assertNotNull(metadata, "successful handshake metadata must be available immediately");
    assertSame(metadata, notifications.poll(3, TimeUnit.SECONDS));
    assertEquals("wss://example.com/audio", metadata.getUrl());
    assertEquals(101, metadata.getStatusCode());
    assertEquals("first-upgrade", metadata.getRequestId());
    assertFalse(metadata.getConnectionId().isEmpty());
    assertFalse(metadata.getHandshakeDuration().isNegative());
    callbacks.connected(response);
    assertSame(metadata, callbacks.getConnectionInfo());
    assertTrue(
        notifications.isEmpty(),
        "getter/repeated connected must not redispatch lifecycle callback");
  }

  private WsConnectionInfo consumeOne(TaskChannel channel) {
    List<String> events = new CopyOnWriteArrayList<>();
    List<Thread> threads = new CopyOnWriteArrayList<>();
    AtomicReference<WsConnectionInfo> connected = new AtomicReference<>();
    AtomicReference<Throwable> failed = new AtomicReference<>();
    ListenerDelivery delivery =
        new ListenerDelivery(
            "listener-ws-test",
            metadata -> {
              connected.set(metadata);
              events.add("connected");
              threads.add(Thread.currentThread());
            },
            () -> {
              events.add("complete");
              threads.add(Thread.currentThread());
            },
            failed::set,
            channel::close);
    deliveries.add(delivery);
    delivery.start(
        channel.connectionInfo(),
        () -> {
          try {
            TaskEvent result = channel.recv(WAIT);
            delivery.dispatch(
                () -> {
                  events.add(result.getEvent());
                  threads.add(Thread.currentThread());
                });
          } finally {
            channel.close();
          }
        });
    assertTrue(delivery.awaitCompletion(WAIT));
    assertNull(failed.get());
    assertEquals(Arrays.asList("connected", "result-generated", "complete"), events);
    for (Thread thread : threads) {
      assertSame(threads.get(0), thread);
      assertNotSame(Thread.currentThread(), thread);
      assertEquals("listener-ws-test", thread.getName());
    }
    return connected.get();
  }

  @Test
  void dedicatedSessionDeliversGenuineHandshakeBeforeData() throws Exception {
    Peer peer = upgrade();
    LinkedBlockingQueue<WsConnectionInfo> lifecycle = new LinkedBlockingQueue<>();
    RequestOptions options =
        RequestOptions.builder().onConnected(lifecycle::add).timeout(WAIT).build();
    try (WsSession session = new WsSession(transport, endpoint(), "dedicated", "audio", options)) {
      session.sendText("dedicated");
      WsConnectionInfo delivered = consumeOne(session);
      assertSame(lifecycle.poll(3, TimeUnit.SECONDS), delivered);
      assertSame(session.connectionInfo(), delivered);
      assertEquals(101, delivered.getStatusCode());
      assertEquals("physical-upgrade", delivered.getRequestId());
      assertEquals(server.url("/ws").toString().replaceFirst("http", "ws"), delivered.getUrl());
      assertEquals(1, server.getRequestCount());
    }
    assertTrue(peer.closed.await(3, TimeUnit.SECONDS), "dedicated socket leaked");
  }

  @Test
  void reusedTaskHandlesDeliverTheSamePhysicalConnectionIdentity() throws Exception {
    Peer peer = upgrade();
    LinkedBlockingQueue<WsConnectionInfo> lifecycle = new LinkedBlockingQueue<>();
    RequestOptions options =
        RequestOptions.builder().onConnected(lifecycle::add).timeout(WAIT).build();
    try (WsConnection connection = new WsConnection(transport, endpoint(), "audio", options)) {
      TaskChannel first = connection.attach("first");
      first.sendText("first");
      WsConnectionInfo firstInfo = consumeOne(first);
      TaskChannel second = connection.attach("second");
      second.sendText("second");
      WsConnectionInfo secondInfo = consumeOne(second);
      assertSame(
          firstInfo, secondInfo, "logical listener start must not invent a new physical handshake");
      assertSame(lifecycle.poll(3, TimeUnit.SECONDS), secondInfo);
      assertEquals(firstInfo.getConnectionId(), secondInfo.getConnectionId());
      assertEquals("physical-upgrade", secondInfo.getRequestId());
      assertEquals(server.url("/ws").toString().replaceFirst("http", "ws"), secondInfo.getUrl());
      assertTrue(lifecycle.isEmpty());
      assertEquals(1, server.getRequestCount());
    }
    assertTrue(peer.closed.await(3, TimeUnit.SECONDS), "shared socket leaked");
  }

  @Test
  void connectedListenerFailureClosesRealSessionAndStopsReceiving() throws Exception {
    Peer peer = upgrade();
    RuntimeException failure = new RuntimeException("listener failure");
    AtomicReference<Throwable> received = new AtomicReference<>();
    AtomicInteger receiveCalls = new AtomicInteger();
    AtomicInteger completes = new AtomicInteger();
    try (WsSession session =
        new WsSession(
            transport,
            endpoint(),
            "failed-listener",
            "audio",
            RequestOptions.builder().timeout(WAIT).build())) {
      ListenerDelivery delivery =
          new ListenerDelivery(
              "listener-ws-test",
              ignored -> {
                throw failure;
              },
              completes::incrementAndGet,
              received::set,
              session::close);
      deliveries.add(delivery);
      delivery.start(session.connectionInfo(), () -> receiveCalls.incrementAndGet());
      assertTrue(delivery.awaitCompletion(WAIT));
      assertSame(failure, received.get());
      assertEquals(0, receiveCalls.get());
      assertEquals(0, completes.get());
      assertEquals(TaskEvent.Kind.LOCAL_CLOSED, session.recv(Duration.ZERO).getKind());
    }
    assertTrue(peer.closed.await(3, TimeUnit.SECONDS), "failure did not close socket");
  }

  @Test
  void explicitCloseWakesBlockedReceiveWithoutReportingSuccessOrError() throws Exception {
    Peer peer = upgrade();
    CountDownLatch receiving = new CountDownLatch(1);
    AtomicReference<TaskEvent.Kind> stopped = new AtomicReference<>();
    AtomicInteger terminals = new AtomicInteger();
    AtomicInteger failureCleanup = new AtomicInteger();
    try (WsSession session =
        new WsSession(
            transport,
            endpoint(),
            "canceled",
            "audio",
            RequestOptions.builder().timeout(WAIT).build())) {
      ListenerDelivery delivery =
          new ListenerDelivery(
              "listener-ws-test",
              ignored -> {},
              terminals::incrementAndGet,
              ignored -> terminals.incrementAndGet(),
              () -> {
                failureCleanup.incrementAndGet();
                session.close();
              });
      deliveries.add(delivery);
      delivery.start(
          session.connectionInfo(),
          () -> {
            receiving.countDown();
            TaskEvent event = session.recv(Duration.ofSeconds(30));
            stopped.set(event == null ? null : event.getKind());
          });
      assertTrue(receiving.await(3, TimeUnit.SECONDS));
      delivery.cancel();
      assertFalse(
          delivery.awaitCompletion(Duration.ZERO), "cancel must not fake receiver completion");
      session.close();
      assertTrue(delivery.awaitCompletion(WAIT));
      assertEquals(TaskEvent.Kind.LOCAL_CLOSED, stopped.get());
      assertEquals(0, terminals.get());
      assertEquals(
          0, failureCleanup.get(), "session close, not helper cancellation, owns protocol cleanup");
    }
    assertTrue(peer.closed.await(3, TimeUnit.SECONDS), "cancellation did not close socket");
  }

  @Test
  void thrownHandshakeFailureCanBeDeliveredAsynchronouslyWithoutReceiveWorkerStart() {
    server.enqueue(new MockResponse().setResponseCode(403).setBody("denied"));
    AtomicReference<Throwable> received = new AtomicReference<>();
    AtomicReference<Thread> callbackThread = new AtomicReference<>();
    AtomicInteger cleanup = new AtomicInteger();
    AtomicInteger connected = new AtomicInteger();
    AtomicInteger complete = new AtomicInteger();
    ListenerDelivery delivery =
        new ListenerDelivery(
            "listener-ws-test",
            ignored -> connected.incrementAndGet(),
            complete::incrementAndGet,
            failure -> {
              received.set(failure);
              callbackThread.set(Thread.currentThread());
            },
            cleanup::incrementAndGet);
    deliveries.add(delivery);
    PermissionDeniedException thrown =
        assertThrows(
            PermissionDeniedException.class,
            () -> {
              // Consuming session contract: retain the synchronous exception and notify the helper
              // outside locks.
              try (WsSession ignored =
                  new WsSession(
                      transport,
                      endpoint(),
                      "rejected",
                      "audio",
                      RequestOptions.builder().timeout(WAIT).build())) {
                fail("handshake unexpectedly succeeded");
              } catch (RuntimeException failure) {
                delivery.fail(failure);
                throw failure;
              }
            });
    assertTrue(delivery.awaitCompletion(WAIT));
    assertSame(thrown, received.get());
    assertNotSame(Thread.currentThread(), callbackThread.get());
    assertEquals("listener-ws-test", callbackThread.get().getName());
    assertEquals(0, connected.get());
    assertEquals(0, complete.get());
    assertEquals(1, cleanup.get());
    assertEquals(1, server.getRequestCount());
  }
}
