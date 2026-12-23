// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.transport.ws;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.errors.Errors;
import com.alibaba.dashscope.errors.SdkErrorCode;
import com.alibaba.dashscope.errors.SdkException;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.transport.RequestTags;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Collections;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okio.ByteString;

/**
 * A shared physical WebSocket multiplexing many tasks by {@code header.task_id} (audio design §7).
 * One daemon reader thread ({@code dashscope-ws-reader}) demuxes inbound frames into per-task
 * queues; user threads block on {@link TaskHandle#recv}. Binary frames carry no task id: the uplink
 * is claimed by the first task to {@code sendBinary}, the downlink by {@link #claimBinaryDownlink}
 * (or implicitly when exactly one task is active). Viable mix: one ASR uplink + one TTS downlink +
 * any number of pure-JSON tasks; two concurrent binary streams on one connection raise {@code
 * sdk.ws.BinaryOwnerConflict}.
 */
@Slf4j
public final class WsConnection implements AutoCloseable {
  private final WebSocket socket;
  private final WsCallbacks callbacks;
  private final LinkedBlockingQueue<RawItem> rawQueue;
  private final ConcurrentHashMap<String, TaskHandle> tasks = new ConcurrentHashMap<>();
  private final AtomicReference<String> uplinkOwner = new AtomicReference<>();
  private final AtomicReference<String> downlinkOwner = new AtomicReference<>();
  private final Object sendLock = new Object();
  private final Object rawQueueLock = new Object();
  // Exclusive ingress and task-generation transitions share this lock. Count accepted items until
  // routing completes, including a frame removed by take() but not yet routed.
  private long pendingRawItems;
  private TaskHandle exclusiveOwner;
  private final AtomicBoolean closed = new AtomicBoolean(false);
  private final AtomicBoolean closeRequested = new AtomicBoolean(false);
  private final AtomicBoolean peerCloseNotified = new AtomicBoolean(false);
  private final AtomicBoolean reusable = new AtomicBoolean(true);
  private final AtomicBoolean physicallyTerminated = new AtomicBoolean(false);
  private final boolean exclusive;
  private volatile Runnable terminationListener;
  private final int maxQueueCapacity;
  private final Thread reader;
  private final CountDownLatch openLatch = new CountDownLatch(1);
  private volatile RuntimeException openFailure;
  private volatile RuntimeException terminalFailure;

  public WsConnection(HttpTransport transport, String url, String module, RequestOptions options) {
    this(transport, url, module, options, queueCapacity(options), connectTimeout(options));
  }

  private static int queueCapacity(RequestOptions options) {
    return options != null && options.getWsQueueCapacity() != null
        ? options.getWsQueueCapacity()
        : 0;
  }

  private static Duration connectTimeout(RequestOptions options) {
    return options != null && options.getTimeout() != null
        ? options.getTimeout()
        : WsSession.DEFAULT_CONNECT_TIMEOUT;
  }

  public WsConnection(
      HttpTransport transport,
      String url,
      String module,
      RequestOptions options,
      int maxQueueCapacity,
      Duration connectTimeout) {
    this(transport, url, module, options, maxQueueCapacity, connectTimeout, true, false);
  }

  /** Starts the upgrade without waiting, so a session can publish and close its current lease. */
  public static WsConnection openAsync(
      HttpTransport transport, String url, String module, RequestOptions options, int capacity) {
    return new WsConnection(
        transport, url, module, options, capacity, connectTimeout(options), false, true);
  }

  private WsConnection(
      HttpTransport transport,
      String url,
      String module,
      RequestOptions options,
      int maxQueueCapacity,
      Duration connectTimeout,
      boolean waitForOpen,
      boolean exclusive) {
    if (maxQueueCapacity < 0) throw new IllegalArgumentException("capacity must be >= 0");
    this.exclusive = exclusive;
    this.maxQueueCapacity = maxQueueCapacity;
    int rawCapacity =
        maxQueueCapacity <= 0
            ? Integer.MAX_VALUE
            : Math.max(
                16,
                maxQueueCapacity > Integer.MAX_VALUE / 2
                    ? Integer.MAX_VALUE
                    : maxQueueCapacity * 2);
    this.rawQueue = new LinkedBlockingQueue<>(rawCapacity);
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    // A pooled socket must not retain historical per-task RequestOptions callbacks.
    RequestOptions callbackOptions =
        exclusive ? RequestOptions.builder().onConnected(opts.getOnConnected()).build() : opts;
    this.callbacks = new WsCallbacks(callbackOptions, transport.config().getOnClose());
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
    // Shared connections must block forever on read (design §5): idle periods are normal and a
    // socket read timeout would kill the single demux reader for ALL tasks. okhttp clears
    // soTimeout and exits the callTimeout watchdog on upgrade today; setting both explicitly
    // keeps the guarantee local. Liveness is the task-level recv timeout on the demux queues,
    // not the socket.
    OkHttpClient.Builder wsClientBuilder =
        transport
            .okhttp()
            .newBuilder()
            .connectTimeout(connectTimeout)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS);
    Duration pingInterval = transport.config().getWsPingInterval();
    wsClientBuilder.pingInterval(pingInterval == null ? Duration.ZERO : pingInterval);
    OkHttpClient wsClient = wsClientBuilder.build();
    log.debug("Opening pooled WebSocket: url={}, module={}", url, module);
    this.socket = wsClient.newWebSocket(builder.build(), new Listener());
    this.reader = new Thread(this::demuxLoop, "dashscope-ws-reader");
    this.reader.setDaemon(true);
    this.reader.start();
    if (waitForOpen) awaitOpen(connectTimeout);
  }

  /**
   * Register a task on this connection. Duplicate task_id / connection already closed (by either
   * side) → {@code sdk.ws.IllegalState}.
   */
  public TaskHandle attach(String taskId) {
    return attach(taskId, maxQueueCapacity);
  }

  public TaskHandle attach(String taskId, int queueCapacity) {
    if (queueCapacity < 0) {
      throw new IllegalArgumentException("queueCapacity must be >= 0");
    }
    if (exclusive) {
      synchronized (rawQueueLock) {
        // Recheck at the actual transition: ingress may race the pool's idle health check.
        if (pendingRawItems != 0 || !tasks.isEmpty()) {
          throw illegalState("attach on exclusive connection with pending task or inbound frames");
        }
        TaskHandle handle = attachTask(taskId, queueCapacity);
        exclusiveOwner = handle; // Identity, not taskId, distinguishes successive equal-ID leases.
        return handle;
      }
    }
    return attachTask(taskId, queueCapacity);
  }

  private TaskHandle attachTask(String taskId, int queueCapacity) {
    if (closed.get() || closeRequested.get()) {
      throw illegalState("attach on closed connection");
    }
    TaskHandle handle = new TaskHandle(taskId, queueCapacity);
    if (tasks.putIfAbsent(taskId, handle) != null) {
      throw illegalState("duplicate task_id " + taskId);
    }
    // Re-check after publishing: if the demux reader terminated while we raced the pre-check, the
    // terminal broadcast may already have passed this handle. Unpublish and fail fast instead of
    // leaving a handle whose recv can only time out.
    if (closed.get()) {
      tasks.remove(taskId, handle);
      handle.detached.set(true);
      throw illegalState("attach on closed connection");
    }
    log.debug("ws task attached: taskId={}, requestId={}", taskId, requestId());
    return handle;
  }

  public int getQueueCapacity() {
    return maxQueueCapacity;
  }

  /** Explicitly claim the binary downlink for a task (TTS start does this automatically). */
  public void claimBinaryDownlink(String taskId) {
    requireAttached(taskId);
    if (!downlinkOwner.compareAndSet(null, taskId) && !taskId.equals(downlinkOwner.get())) {
      throw binaryConflict(
          "downlink already claimed by " + downlinkOwner.get() + ", " + taskId + " cannot claim");
    }
  }

  /** Explicitly claim the binary uplink before the first frame (ASR start does this). */
  public void claimBinaryUplink(String taskId) {
    requireAttached(taskId);
    if (!uplinkOwner.compareAndSet(null, taskId) && !taskId.equals(uplinkOwner.get())) {
      throw binaryConflict(
          "uplink already claimed by " + uplinkOwner.get() + ", " + taskId + " cannot claim");
    }
  }

  private void requireAttached(String taskId) {
    if (!tasks.containsKey(taskId)) {
      throw illegalState("task_id " + taskId + " is not attached");
    }
  }

  public void awaitOpen(Duration connectTimeout) {
    boolean opened;
    try {
      opened = openLatch.await(connectTimeout.toMillis(), TimeUnit.MILLISECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      abortReader();
      throw Errors.connection(SdkErrorCode.SDK_CONNECTION_INTERRUPTED, "websocket connect", e);
    }
    if (!opened) {
      abortReader();
      throw Errors.timeout(
          SdkErrorCode.SDK_TIMEOUT, "websocket handshake after " + connectTimeout, null);
    }
    if (openFailure != null) {
      abortReader();
      throw openFailure;
    }
    if (!isHealthy()) throw illegalState("connection terminated during handshake");
  }

  RuntimeException getOpenFailure() {
    return openFailure;
  }

  /** Conservative physical health, independent of terminal delivery/consumption. */
  public boolean isHealthy() {
    return reusable.get()
        && !physicallyTerminated.get()
        && !closed.get()
        && !closeRequested.get()
        && !peerCloseNotified.get()
        && openFailure == null
        && terminalFailure == null;
  }

  public boolean isIdleEligible() {
    synchronized (rawQueueLock) {
      return isHealthy()
          && callbacks.getConnectionInfo() != null
          && tasks.isEmpty()
          && uplinkOwner.get() == null
          && downlinkOwner.get() == null
          && rawQueue.isEmpty()
          && pendingRawItems == 0;
    }
  }

  void onTermination(Runnable listener) {
    terminationListener = listener;
    if (physicallyTerminated.get()) listener.run();
  }

  private void notifyTermination() {
    Runnable listener = terminationListener;
    if (listener != null) listener.run();
  }

  /**
   * Constructor failure path: the constructor never returns the instance, so {@link #close()} is
   * unreachable; discard pending frames, cancel the socket AND interrupt the reader, otherwise it
   * blocks on {@code rawQueue.take()} forever, leaking the thread and the whole object graph.
   */
  private void abortReader() {
    cancel();
  }

  private boolean closeRawQueue() {
    synchronized (rawQueueLock) {
      boolean firstClose = closed.compareAndSet(false, true);
      // Serialize with enqueueRaw: an already-running callback cannot retain a late frame.
      rawQueue.clear();
      pendingRawItems = 0;
      exclusiveOwner = null;
      return firstClose;
    }
  }

  private void demuxLoop() {
    try {
      while (!closed.get()) {
        RawItem item = rawQueue.take();
        if (closed.get()) {
          return;
        }
        // Both terminal exits leave the connection dead: later attach() must fail fast.
        if (item.failure != null) {
          failConnection(item.failure);
          return;
        }
        if (item.closeCode != null) {
          if (closeRawQueue()) {
            broadcast(TaskEvent.closed(item.closeCode, item.closeReason));
            markAllDetached();
            tasks.clear();
          }
          return;
        }
        if (exclusive) {
          routeExclusive(item);
          continue;
        }
        if (item.binary != null) {
          routeBinary(item.binary.asByteBuffer());
          continue;
        }
        routeText(item.text);
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      failConnection(
          Errors.connection(SdkErrorCode.SDK_CONNECTION_INTERRUPTED, "websocket reader", e));
    } catch (RuntimeException e) {
      // No routing failure may silently kill the sole reader while leaving attach() usable.
      failConnection(e);
    } finally {
      closeRawQueue();
    }
  }

  private void routeExclusive(RawItem item) {
    TaskEvent event =
        item.binary != null
            ? TaskEvent.binary(item.binary.asByteBuffer())
            : TaskProtocol.parse(item.text);
    boolean terminal =
        TaskProtocol.TASK_FINISHED.equals(event.getEvent())
            || TaskProtocol.TASK_FAILED.equals(event.getEvent());
    TaskHandle target;
    synchronized (rawQueueLock) {
      if (closed.get()) return;
      target = item.owner;
      if (target == null
          || target != exclusiveOwner
          || tasks.get(target.taskId) != target
          || (event.getKind() == TaskEvent.Kind.TEXT && !target.taskId.equals(event.getTaskId()))) {
        throw TaskProtocol.protocolError("unexpected task generation on exclusive socket");
      }
      if (TaskProtocol.TASK_FAILED.equals(event.getEvent())
          || (event.getErrorCode() != null && !event.getErrorCode().isEmpty())
          || (event.getErrorMessage() != null && !event.getErrorMessage().isEmpty())) {
        reusable.set(false);
      }
      if (terminal) {
        target.terminalEvent = event;
        target.terminalReceived = true;
        unregisterTerminal(target.taskId);
        // The destination is now irrevocably the old handle. Complete terminal accounting before
        // publishing, so a fast consumer can release a healthy socket without a reader-busy race.
        pendingRawItems--;
      }
    }
    // Never nest rawQueueLock -> inbox: overflow reserves its cause under inbox -> rawQueueLock.
    // Routing uses the validated handle, not a second lookup of a potentially newer lane owner.
    target.enqueue(event);
    if (!terminal) {
      synchronized (rawQueueLock) {
        if (!closed.get()) pendingRawItems--;
      }
    }
  }

  private void routeText(String text) {
    TaskEvent event;
    try {
      event = TaskProtocol.parse(text);
    } catch (RuntimeException e) {
      failConnection(e);
      return;
    }
    if (TaskProtocol.TASK_FAILED.equals(event.getEvent())
        || (event.getErrorCode() != null && !event.getErrorCode().isEmpty())
        || (event.getErrorMessage() != null && !event.getErrorMessage().isEmpty())) {
      reusable.set(false);
    }
    TaskHandle handle = tasks.get(event.getTaskId());
    if (handle == null) {
      if (exclusive) {
        failConnection(TaskProtocol.protocolError("unexpected task event on exclusive socket"));
        return;
      }
      // An event for a task that already terminated (or was never attached here); dropping is
      // safe because its terminal event was already delivered when it unregistered.
      log.warn(
          "ws event for unknown task {} (event={}), dropped", event.getTaskId(), event.getEvent());
      return;
    }
    boolean terminal =
        TaskProtocol.TASK_FINISHED.equals(event.getEvent())
            || TaskProtocol.TASK_FAILED.equals(event.getEvent());
    if (terminal) {
      // Release headerless binary ownership before publishing the terminal event. Publishing first
      // lets a fast consumer start the next sequential task while the demux thread still retains
      // the old owner, producing a spurious BinaryOwnerConflict.
      handle.terminalEvent = event;
      handle.terminalReceived = true;
      unregisterTerminal(event.getTaskId());
    }
    handle.enqueue(event);
  }

  private void routeBinary(ByteBuffer bytes) {
    String owner = downlinkOwner.get();
    TaskHandle target = owner != null ? tasks.get(owner) : null;
    if (target == null) {
      Iterator<TaskHandle> active = tasks.values().iterator();
      if (active.hasNext()) {
        target = active.next();
      }
      if (target == null || active.hasNext()) {
        failConnection(binaryConflict("unclaimed binary frame without a unique active task"));
        return;
      }
    }
    target.enqueue(TaskEvent.binary(bytes));
  }

  private void broadcast(TaskEvent event) {
    for (TaskHandle handle : tasks.values()) {
      handle.enqueue(event);
    }
  }

  private void unregisterTerminal(String taskId) {
    TaskHandle handle = tasks.remove(taskId);
    if (handle != null) {
      handle.detached.set(true);
      log.debug("ws task detached: taskId={}, requestId={}", taskId, requestId());
    }
    releaseOwner(uplinkOwner, taskId);
    releaseOwner(downlinkOwner, taskId);
  }

  private static void releaseOwner(AtomicReference<String> owner, String taskId) {
    while (true) {
      String current = owner.get();
      if (!taskId.equals(current)) {
        return;
      }
      // compareAndSet compares object identity. Use the exact value read from the AtomicReference,
      // not the equal-but-distinct task_id String parsed from the terminal JSON frame.
      if (owner.compareAndSet(current, null)) {
        return;
      }
    }
  }

  private boolean ownsBinaryLane(String taskId) {
    return taskId.equals(uplinkOwner.get()) || taskId.equals(downlinkOwner.get());
  }

  private void detach(TaskHandle handle) {
    String taskId = handle.taskId;
    if (ownsBinaryLane(taskId)) {
      failConnection(
          illegalState(
              "binary task "
                  + taskId
                  + " detached before task-finished; closing shared connection to prevent"
                  + " cross-task audio"));
      return;
    }
    tasks.remove(taskId, handle);
    handle.signalLocalClose();
  }

  private void failConnection(RuntimeException failure) {
    reusable.set(false);
    if (openLatch.getCount() > 0) {
      openFailure = failure;
      openLatch.countDown();
    }
    synchronized (rawQueueLock) {
      if (closed.get()) {
        return;
      }
      if (terminalFailure == null) {
        terminalFailure = failure;
      } else {
        failure = terminalFailure;
      }
      closeRawQueue();
    }
    socket.cancel();
    reader.interrupt();
    broadcast(TaskEvent.failure(failure));
    markAllDetached();
    tasks.clear();
  }

  private void markAllDetached() {
    for (TaskHandle handle : tasks.values()) {
      handle.detached.set(true);
    }
  }

  private void enqueueRaw(RawItem item) {
    boolean accepted;
    synchronized (rawQueueLock) {
      if (closed.get()) {
        return;
      }
      if (exclusive) item.owner = exclusiveOwner;
      accepted = rawQueue.offer(item);
      if (accepted && exclusive) pendingRawItems++;
    }
    if (!accepted) {
      failConnection(Errors.fromSdkErrorCode(SdkErrorCode.SDK_WS_QUEUE_CAPACITY_EXCEEDED));
    }
  }

  private SdkException binaryConflict(String detail) {
    return Errors.fromSdkErrorCode(
        SdkErrorCode.SDK_WS_BINARY_OWNER_CONFLICT, Collections.singletonMap("detail", detail));
  }

  private static SdkException illegalState(String detail) {
    return Errors.fromSdkErrorCode(
        SdkErrorCode.SDK_WS_ILLEGAL_STATE, Collections.singletonMap("detail", detail));
  }

  private void sendText(String json) {
    if (closed.get()) {
      if (terminalFailure != null) {
        throw terminalFailure;
      }
      throw illegalState("send on closed connection");
    }
    log.debug("ws send text: {}", WsSession.abbreviateFrame(json));
    synchronized (sendLock) {
      if (!socket.send(json)) {
        throw Errors.fromSdkErrorCode(SdkErrorCode.SDK_WS_UPSTREAM_QUEUE_FULL);
      }
    }
  }

  private void sendBinary(String taskId, ByteBuffer data) {
    if (closed.get()) {
      if (terminalFailure != null) {
        throw terminalFailure;
      }
      throw illegalState("send on closed connection");
    }
    if (!uplinkOwner.compareAndSet(null, taskId) && !taskId.equals(uplinkOwner.get())) {
      throw binaryConflict(
          "uplink already claimed by " + uplinkOwner.get() + ", " + taskId + " cannot send");
    }
    log.debug("ws send binary: taskId={}, bytes={}", taskId, data.remaining());
    synchronized (sendLock) {
      if (!socket.send(ByteString.of(data))) {
        throw Errors.fromSdkErrorCode(SdkErrorCode.SDK_WS_UPSTREAM_QUEUE_FULL);
      }
    }
  }

  private String requestId() {
    WsConnectionInfo info = callbacks.getConnectionInfo();
    return info == null || info.getRequestId() == null ? "unknown" : info.getRequestId();
  }

  private void closeSocket(WebSocket webSocket, int code, String reason) {
    if (closeRequested.compareAndSet(false, true) && !webSocket.close(code, reason)) {
      webSocket.cancel();
    }
  }

  /** Immediately aborts the physical socket and wakes all open/receive waiters. */
  public void cancel() {
    reusable.set(false);
    closeRequested.set(true);
    boolean notifyTasks = closeRawQueue();
    synchronized (sendLock) {
      if (openLatch.getCount() > 0) {
        openFailure = illegalState("connection cancelled during handshake");
        openLatch.countDown();
      }
      socket.cancel();
    }
    reader.interrupt();
    if (notifyTasks) {
      broadcast(TaskEvent.failure(illegalState("connection cancelled")));
      markAllDetached();
      tasks.clear();
    }
  }

  /** Broadcasts a connection-closed failure to all unfinished tasks and joins the reader (2s). */
  @Override
  public void close() {
    reusable.set(false);
    boolean notifyTasks = closeRawQueue();
    synchronized (sendLock) {
      if (openLatch.getCount() > 0) {
        openFailure = illegalState("connection closed during handshake");
        openLatch.countDown();
        closeRequested.set(true);
        socket.cancel();
      } else {
        closeSocket(socket, 1000, "bye");
      }
    }
    reader.interrupt();
    // Never wait under rawQueueLock or join this reader from itself.
    if (Thread.currentThread() != reader) {
      try {
        reader.join(2000);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    }
    if (notifyTasks) {
      broadcast(
          TaskEvent.failure(
              Errors.connection(SdkErrorCode.SDK_CONNECTION_ERROR, "websocket closed", null)));
      markAllDetached();
      tasks.clear();
    }
  }

  /**
   * One task's channel over this shared connection. {@link #close} detaches the task only; a
   * binary-lane owner closed before its terminal event tears the connection down.
   */
  public final class TaskHandle implements TaskChannel {
    private final String taskId;
    private final LinkedBlockingQueue<TaskEvent> inbox;
    private final AtomicBoolean detached = new AtomicBoolean(false);
    private final AtomicBoolean overflowed = new AtomicBoolean(false);
    private volatile boolean terminalReceived;
    private volatile TaskEvent terminalEvent;
    private boolean locallyClosed;

    private TaskHandle(String taskId, int queueCapacity) {
      this.taskId = taskId;
      this.inbox =
          queueCapacity > 0
              ? new LinkedBlockingQueue<>(queueCapacity)
              : new LinkedBlockingQueue<>();
    }

    @Override
    public void awaitOpen(Duration timeout) {
      WsConnection.this.awaitOpen(timeout);
    }

    @Override
    public void release() {
      close();
    }

    @Override
    public void cancel() {
      deactivate();
      WsConnection.this.cancel();
    }

    /** Pool-only retirement, including after terminal unregister, to wake a concurrent receiver. */
    void deactivate() {
      detached.set(true);
      signalLocalClose();
    }

    @Override
    public WsConnectionInfo connectionInfo() {
      return callbacks.getConnectionInfo();
    }

    @Override
    public String taskId() {
      return taskId;
    }

    /**
     * True only after the transport observes task-finished or task-failed, before detaching. The
     * pending event still needs receiving; this does not permit sends on a detached task.
     */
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
      if (detached.get()) {
        if (terminalFailure != null) {
          throw terminalFailure;
        }
        throw illegalState("send on detached task " + taskId);
      }
      WsConnection.this.sendText(json);
    }

    @Override
    public void sendBinary(ByteBuffer data) {
      if (detached.get()) {
        if (terminalFailure != null) {
          throw terminalFailure;
        }
        throw illegalState("sendBinary on detached task " + taskId);
      }
      WsConnection.this.sendBinary(taskId, data);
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
    public TaskEvent recv(Duration timeout) {
      TaskEvent event;
      try {
        event = inbox.poll(timeout.toMillis(), TimeUnit.MILLISECONDS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw Errors.connection(
            SdkErrorCode.SDK_CONNECTION_INTERRUPTED, "waiting for task event", e);
      }
      if (event != null && event.getKind() == TaskEvent.Kind.FAILURE) {
        throw event.getFailure();
      }
      return event;
    }

    @Override
    public void close() {
      if (detached.compareAndSet(false, true)) {
        detach(this);
      }
    }

    private void enqueue(TaskEvent event) {
      RuntimeException failure;
      synchronized (inbox) {
        if (locallyClosed || overflowed.get() || inbox.offer(event)) {
          return;
        }
        overflowed.set(true);
        failure = Errors.fromSdkErrorCode(SdkErrorCode.SDK_WS_QUEUE_CAPACITY_EXCEEDED);
        synchronized (rawQueueLock) {
          // Reserve the cause before a fast receiver can close its binary-owning handle.
          if (terminalFailure == null && !closed.get()) {
            terminalFailure = failure;
          } else if (terminalFailure != null) {
            failure = terminalFailure;
          }
        }
        inbox.clear();
        inbox.offer(TaskEvent.failure(failure));
      }
      // Broadcast outside the task lock to avoid nested locks across co-tenants.
      failConnection(failure);
    }

    private void signalLocalClose() {
      synchronized (inbox) {
        locallyClosed = true;
        inbox.clear();
        inbox.offer(TaskEvent.localClosed());
      }
    }
  }

  private static final class RawItem {
    // Written before queue publication under rawQueueLock; only used for exclusive sockets.
    TaskHandle owner;
    final String text;
    final ByteString binary;
    final Integer closeCode;
    final String closeReason;
    final RuntimeException failure;

    private RawItem(
        String text,
        ByteString binary,
        Integer closeCode,
        String closeReason,
        RuntimeException failure) {
      this.text = text;
      this.binary = binary;
      this.closeCode = closeCode;
      this.closeReason = closeReason;
      this.failure = failure;
    }

    static RawItem text(String text) {
      return new RawItem(text, null, null, null, null);
    }

    static RawItem binary(ByteString binary) {
      return new RawItem(null, binary, null, null, null);
    }

    static RawItem closed(int code, String reason) {
      return new RawItem(null, null, code, reason, null);
    }

    static RawItem failure(RuntimeException failure) {
      return new RawItem(null, null, null, null, failure);
    }
  }

  private final class Listener extends WebSocketListener {
    @Override
    public void onOpen(WebSocket webSocket, Response response) {
      synchronized (sendLock) {
        if (closed.get() || closeRequested.get()) {
          webSocket.cancel();
          return;
        }
        callbacks.connected(response);
        WsConnectionInfo info = callbacks.getConnectionInfo();
        log.info(
            "WebSocket connected: url={}, status={}, requestId={}, handshakeMs={}",
            info.getUrl(),
            info.getStatusCode(),
            info.getRequestId(),
            info.getHandshakeDuration().toMillis());
        openLatch.countDown();
      }
    }

    @Override
    public void onMessage(WebSocket webSocket, String text) {
      log.debug("ws recv text: {}", WsSession.abbreviateFrame(text));
      if (!closed.get()) {
        enqueueRaw(RawItem.text(text));
      }
    }

    @Override
    public void onMessage(WebSocket webSocket, ByteString bytes) {
      log.debug("ws recv binary: {} bytes", bytes.size());
      if (!closed.get()) {
        enqueueRaw(RawItem.binary(bytes));
      }
    }

    @Override
    public void onClosing(WebSocket webSocket, int code, String reason) {
      log.debug("ws closing: code={}, reason={}, requestId={}", code, reason, requestId());
      reusable.set(false);
      callbacks.closing(code, reason);
      // 1005 denotes an empty peer Close frame and cannot be sent on the wire.
      closeSocket(webSocket, code == 1005 ? 1000 : code, reason);
      notifyPeerClose(code, reason);
    }

    @Override
    public void onClosed(WebSocket webSocket, int code, String reason) {
      log.debug("ws closed: code={}, reason={}, requestId={}", code, reason, requestId());
      physicallyTerminated.set(true);
      reusable.set(false);
      callbacks.closed(code, reason);
      notifyPeerClose(code, reason);
      notifyTermination();
    }

    private void notifyPeerClose(int code, String reason) {
      // Both callbacks can precede the demux reader: reserve only one raw queue slot.
      if (!closed.get() && peerCloseNotified.compareAndSet(false, true)) {
        enqueueRaw(RawItem.closed(code, reason));
      }
    }

    @Override
    public void onFailure(WebSocket webSocket, Throwable t, Response response) {
      reusable.set(false);
      RuntimeException mapped = WsSession.mapFailure(t, response);
      log.warn(
          "ws failure: {}, httpStatus={}, requestId={}",
          mapped.getMessage(),
          response == null ? "none" : response.code(),
          requestId());
      callbacks.failed(mapped);
      synchronized (sendLock) {
        if (openLatch.getCount() > 0) {
          openFailure = mapped;
          openLatch.countDown();
        }
      }
      // The pool may observe termination while still registering a new lease.
      physicallyTerminated.set(true);
      if (!closed.get()) enqueueRaw(RawItem.failure(mapped));
      notifyTermination();
    }
  }
}
