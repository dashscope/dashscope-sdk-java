// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.transport.ws;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.errors.Errors;
import com.alibaba.dashscope.errors.SdkErrorCode;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.RequestTags;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okio.ByteString;

/**
 * A single task over a dedicated WebSocket (audio design §3). No SDK-spawned threads: OkHttp's
 * socket reader hands events into a queue and {@link #recv} blocks the caller's thread on it.
 * Events whose {@code task_id} differs from this session's task are protocol errors.
 */
@Slf4j
public final class WsSession implements TaskChannel {
  /** Handshake (ws upgrade) timeout; audio design §5. */
  public static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(60);

  /** Frames may embed base64 audio; keep logs bounded while preserving the JSON head. */
  public static String abbreviateFrame(String text) {
    if (text == null || text.length() <= 1024) {
      return text;
    }
    return text.substring(0, 1024) + "...(" + text.length() + " chars)";
  }

  private final String taskId;
  private final WsCallbacks callbacks;
  private final WebSocket socket;
  private final Duration connectTimeout;
  private final LinkedBlockingQueue<TaskEvent> inbox;
  private final int maxQueueCapacity;
  private final Object sendLock = new Object();
  private final AtomicBoolean closed = new AtomicBoolean(false);
  private final AtomicBoolean closeRequested = new AtomicBoolean(false);
  private final AtomicBoolean peerClosed = new AtomicBoolean(false);
  private final AtomicBoolean overflowed = new AtomicBoolean(false);
  private final CountDownLatch openLatch = new CountDownLatch(1);
  private volatile RuntimeException openFailure;
  private volatile boolean terminalReceived;
  private volatile TaskEvent terminalEvent;

  public WsSession(
      HttpTransport transport, String url, String taskId, String module, RequestOptions options) {
    this(transport, url, taskId, module, options, queueCapacity(options), connectTimeout(options));
  }

  private static int queueCapacity(RequestOptions options) {
    return options != null && options.getWsQueueCapacity() != null
        ? options.getWsQueueCapacity()
        : 0;
  }

  private static Duration connectTimeout(RequestOptions options) {
    return options != null && options.getTimeout() != null
        ? options.getTimeout()
        : DEFAULT_CONNECT_TIMEOUT;
  }

  /**
   * @param maxQueueCapacity 0 = unbounded downlink queue; overflow raises QueueCapacityExceeded.
   */
  public WsSession(
      HttpTransport transport,
      String url,
      String taskId,
      String module,
      RequestOptions options,
      int maxQueueCapacity,
      Duration connectTimeout) {
    this(transport, url, taskId, module, options, maxQueueCapacity, connectTimeout, true);
  }

  public static WsSession openAsync(
      HttpTransport transport, String url, String taskId, String module, RequestOptions options) {
    return new WsSession(
        transport,
        url,
        taskId,
        module,
        options,
        queueCapacity(options),
        connectTimeout(options),
        false);
  }

  private WsSession(
      HttpTransport transport,
      String url,
      String taskId,
      String module,
      RequestOptions options,
      int maxQueueCapacity,
      Duration connectTimeout,
      boolean waitForOpen) {
    this.taskId = taskId;
    this.connectTimeout = connectTimeout;
    this.maxQueueCapacity = maxQueueCapacity;
    this.inbox =
        maxQueueCapacity > 0
            ? new LinkedBlockingQueue<>(maxQueueCapacity)
            : new LinkedBlockingQueue<>();
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    this.callbacks = new WsCallbacks(opts, transport.config().getOnClose());
    String apiKey = opts.getApiKey() != null ? opts.getApiKey() : transport.config().getApiKey();
    if (apiKey == null || apiKey.isEmpty()) {
      throw Errors.fromSdkErrorCode(SdkErrorCode.SDK_INVALID_API_KEY);
    }
    String workspace =
        opts.getWorkspace() != null ? opts.getWorkspace() : transport.config().getWorkspace();
    Request.Builder builder =
        new Request.Builder()
            .url(url)
            .tag(RequestTags.NoRetry.class, RequestTags.NoRetry.INSTANCE)
            .tag(RequestTags.Auth.class, new RequestTags.Auth(apiKey, workspace));
    if (module != null && !module.isEmpty()) {
      builder.tag(RequestTags.Module.class, new RequestTags.Module(module));
    }
    for (Map.Entry<String, String> e : opts.getHeaders().entrySet()) {
      builder.header(e.getKey(), e.getValue());
    }
    OkHttpClient.Builder wsClientBuilder =
        transport.okhttp().newBuilder().connectTimeout(connectTimeout);
    Duration pingInterval = transport.config().getWsPingInterval();
    if (pingInterval != null && !pingInterval.isZero() && !pingInterval.isNegative()) {
      wsClientBuilder.pingInterval(pingInterval);
    }
    OkHttpClient wsClient = wsClientBuilder.build();
    log.debug("Opening WebSocket session: url={}, taskId={}, module={}", url, taskId, module);
    this.socket = wsClient.newWebSocket(builder.build(), new Listener());
    if (waitForOpen) {
      awaitOpen();
    }
  }

  public void awaitOpen() {
    awaitOpen(connectTimeout);
  }

  @Override
  public void awaitOpen(Duration connectTimeout) {
    boolean opened;
    try {
      opened = openLatch.await(connectTimeout.toMillis(), TimeUnit.MILLISECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      socket.cancel();
      throw Errors.connection(SdkErrorCode.SDK_CONNECTION_INTERRUPTED, "websocket connect", e);
    }
    if (!opened) {
      socket.cancel();
      throw Errors.timeout(
          SdkErrorCode.SDK_TIMEOUT, "websocket handshake after " + connectTimeout, null);
    }
    if (openFailure != null) {
      socket.cancel();
      throw openFailure;
    }
  }

  private void enqueue(TaskEvent event) {
    if (closed.get()) {
      return;
    }
    if (maxQueueCapacity > 0 && !inbox.offer(event)) {
      // Never drop frames silently: surface the overflow to the consumer, then the connection
      // is torn down because protocol sync is lost (audio design §4).
      if (overflowed.compareAndSet(false, true)) {
        inbox.clear();
        inbox.offer(
            TaskEvent.failure(
                Errors.fromSdkErrorCode(SdkErrorCode.SDK_WS_QUEUE_CAPACITY_EXCEEDED)));
        socket.cancel();
      }
      return;
    }
    if (maxQueueCapacity == 0) {
      inbox.offer(event);
    }
  }

  @Override
  public void notifyTaskStarted(TaskEvent event, Consumer<WsTaskInfo> callback) {
    callbacks.taskStarted(event, callback);
  }

  @Override
  public <T> void notifyLifecycle(T info, Consumer<T> callback) {
    callbacks.notifyLifecycle(info, callback);
  }

  @Override
  public WsConnectionInfo connectionInfo() {
    return callbacks.getConnectionInfo();
  }

  @Override
  public String taskId() {
    return taskId;
  }

  @Override
  public boolean isTerminalReceived() {
    return terminalReceived;
  }

  @Override
  public TaskEvent terminalEvent() {
    return terminalEvent;
  }

  @Override
  public void sendText(String json) {
    ensureOpen();
    log.debug("ws send text: taskId={}, frame={}", taskId, abbreviateFrame(json));
    synchronized (sendLock) {
      if (!socket.send(json)) {
        throw Errors.fromSdkErrorCode(SdkErrorCode.SDK_WS_UPSTREAM_QUEUE_FULL);
      }
    }
  }

  @Override
  public void sendBinary(ByteBuffer data) {
    ensureOpen();
    log.debug("ws send binary: taskId={}, bytes={}", taskId, data.remaining());
    synchronized (sendLock) {
      if (!socket.send(ByteString.of(data))) {
        throw Errors.fromSdkErrorCode(SdkErrorCode.SDK_WS_UPSTREAM_QUEUE_FULL);
      }
    }
  }

  @Override
  public TaskEvent recv(Duration timeout) {
    TaskEvent event;
    try {
      event = inbox.poll(timeout.toMillis(), TimeUnit.MILLISECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw Errors.connection(SdkErrorCode.SDK_CONNECTION_INTERRUPTED, "waiting for task event", e);
    }
    if (event != null && event.getKind() == TaskEvent.Kind.FAILURE) {
      throw event.getFailure();
    }
    return event;
  }

  private void ensureOpen() {
    if (closed.get() || peerClosed.get()) {
      throw Errors.fromSdkErrorCode(
          SdkErrorCode.SDK_WS_ILLEGAL_STATE,
          java.util.Collections.singletonMap("detail", "send on closed session"));
    }
  }

  /** Idempotent: graceful 1000 close. Safe to call from any thread, any number of times. */
  @Override
  public void close() {
    if (closed.compareAndSet(false, true)) {
      inbox.clear();
      inbox.offer(TaskEvent.localClosed());
      synchronized (sendLock) {
        if (openLatch.getCount() != 0) {
          openFailure = Errors.fromSdkErrorCode(SdkErrorCode.SDK_WS_ILLEGAL_STATE);
          openLatch.countDown();
          socket.cancel();
        } else {
          closeSocket(socket, 1000, "bye");
        }
      }
    }
  }

  @Override
  public void release() {
    close();
  }

  @Override
  public void cancel() {
    synchronized (sendLock) {
      closed.set(true);
      closeRequested.set(true);
      openFailure = Errors.fromSdkErrorCode(SdkErrorCode.SDK_WS_ILLEGAL_STATE);
      openLatch.countDown();
      inbox.clear();
      inbox.offer(TaskEvent.localClosed());
      socket.cancel();
    }
  }

  private void closeSocket(WebSocket webSocket, int code, String reason) {
    if (closeRequested.compareAndSet(false, true) && !webSocket.close(code, reason)) {
      webSocket.cancel();
    }
  }

  private final class Listener extends WebSocketListener {
    @Override
    public void onOpen(WebSocket webSocket, Response response) {
      synchronized (sendLock) {
        if (closed.get()) {
          webSocket.cancel();
          return;
        }
        callbacks.connected(response);
        WsConnectionInfo info = callbacks.getConnectionInfo();
        log.info(
            "WebSocket connected: url={}, status={}, requestId={}, handshakeMs={}, taskId={}",
            info.getUrl(),
            info.getStatusCode(),
            info.getRequestId(),
            info.getHandshakeDuration().toMillis(),
            taskId);
        openLatch.countDown();
      }
    }

    @Override
    public void onMessage(WebSocket webSocket, String text) {
      log.debug("ws recv text: taskId={}, frame={}", taskId, abbreviateFrame(text));
      if (closed.get()) {
        return;
      }
      TaskEvent event;
      try {
        event = TaskProtocol.parse(text);
      } catch (RuntimeException e) {
        enqueue(TaskEvent.failure(e));
        return;
      }
      if (event.getTaskId() != null && !taskId.equals(event.getTaskId())) {
        enqueue(
            TaskEvent.failure(
                TaskProtocol.protocolError(
                    "event for task " + event.getTaskId() + " on session " + taskId)));
        return;
      }
      if (TaskProtocol.TASK_FINISHED.equals(event.getEvent())
          || TaskProtocol.TASK_FAILED.equals(event.getEvent())) {
        terminalEvent = event;
        terminalReceived = true;
      }
      enqueue(event);
    }

    @Override
    public void onMessage(WebSocket webSocket, ByteString bytes) {
      log.debug("ws recv binary: taskId={}, bytes={}", taskId, bytes.size());
      if (!closed.get()) {
        enqueue(TaskEvent.binary(bytes.asByteBuffer()));
      }
    }

    @Override
    public void onClosing(WebSocket webSocket, int code, String reason) {
      log.debug("ws closing: taskId={}, code={}, reason={}", taskId, code, reason);
      callbacks.closing(code, reason);
      // 1005 represents an empty peer Close and is not a legal outbound status.
      closeSocket(webSocket, code == 1005 ? 1000 : code, reason);
      if (peerClosed.compareAndSet(false, true)) {
        enqueue(TaskEvent.closed(code, reason));
      }
    }

    @Override
    public void onClosed(WebSocket webSocket, int code, String reason) {
      log.debug("ws closed: taskId={}, code={}, reason={}", taskId, code, reason);
      callbacks.closed(code, reason);
      if (peerClosed.compareAndSet(false, true)) {
        enqueue(TaskEvent.closed(code, reason));
      }
    }

    @Override
    public void onFailure(WebSocket webSocket, Throwable t, Response response) {
      RuntimeException mapped = mapFailure(t, response);
      log.warn(
          "ws session failure: taskId={}, error={}, httpStatus={}",
          taskId,
          mapped.getMessage(),
          response == null ? "none" : response.code());
      callbacks.failed(mapped);
      synchronized (sendLock) {
        if (openLatch.getCount() != 0) {
          openFailure = mapped;
          openLatch.countDown();
        } else if (!closed.get()) {
          enqueue(TaskEvent.failure(mapped));
        }
      }
    }
  }

  /** Maps a websocket failure to the exception family; reused by the realtime session. */
  public static RuntimeException mapFailure(Throwable t, Response response) {
    if (response != null) {
      try {
        return Errors.fromStatus(
            response.code(),
            null,
            "websocket handshake failed: HTTP " + response.code(),
            JsonSupport.findRequestId(response.headers().toMultimap()),
            null,
            null);
      } finally {
        // OkHttp transfers ownership of a failed WebSocket handshake response to the listener.
        // Closing it here prevents connection/response-body leaks on 4xx/5xx upgrades.
        response.close();
      }
    }
    return Errors.connection(
        SdkErrorCode.SDK_CONNECTION_ERROR, "websocket failure: " + t.getMessage(), t);
  }
}
