// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.transport.ws;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.config.ResolvedConfig;
import com.alibaba.dashscope.errors.Errors;
import com.alibaba.dashscope.errors.SdkErrorCode;
import com.alibaba.dashscope.transport.HttpTransport;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import okhttp3.Request;

/**
 * SDK-internal sequential run-task pool. Each physical connection has one exclusive lease, never
 * concurrent tasks. Demand above the idle bound creates sockets instead of waiting for a borrower.
 */
@Slf4j
public final class WsConnectionPool implements AutoCloseable {
  private final Object lock = new Object();
  private final Set<Entry> entries = new HashSet<>();
  // Includes sockets being retired outside lock, until actual onClosed/onFailure.
  private final Set<WsConnection> ownedSockets = new HashSet<>();
  private final ArrayDeque<Entry> idle = new ArrayDeque<>();
  private final int maxIdle;
  private final long keepAliveNanos;
  private ScheduledExecutorService expiry;
  private boolean closed;

  public WsConnectionPool(ResolvedConfig owner) {
    maxIdle = Math.max(0, owner.getMaxIdleConnections());
    keepAliveNanos = Math.max(0, owner.getKeepAlive().toNanos());
  }

  /**
   * Initiates, but does not wait for, a new upgrade; call channel.awaitOpen after publishing it.
   */
  public TaskChannel acquire(
      HttpTransport transport,
      String url,
      String module,
      RequestOptions options,
      String taskId,
      int capacity,
      boolean uplink,
      boolean downlink) {
    if (capacity < 0) throw new IllegalArgumentException("capacity must be >= 0");
    if (taskId == null || taskId.isEmpty())
      throw new IllegalArgumentException("taskId is required");
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    Key key = new Key(transport, url, module, opts, capacity);
    Entry entry = null;
    Object token = new Object();
    List<WsConnection> discard = new ArrayList<>();
    synchronized (lock) {
      if (closed) throw inactive();
      long now = System.nanoTime();
      Iterator<Entry> iterator = idle.iterator();
      while (iterator.hasNext()) {
        Entry candidate = iterator.next();
        if (now - candidate.returnedAt >= keepAliveNanos
            || !candidate.connection.isIdleEligible()) {
          iterator.remove();
          entries.remove(candidate);
          discard.add(candidate.connection);
        } else if (entry == null && candidate.key.equals(key)) {
          iterator.remove();
          entry = candidate;
        }
      }
      if (entry == null) {
        entry = new Entry(key);
        entries.add(
            entry); // Creation reservation: close also rejects and cancels racing creations.
      }
      entry.owner = token;
    }
    for (WsConnection connection : discard) connection.close();
    final Entry selected = entry;
    WsConnection connection = selected.connection;
    log.debug(
        "ws pool acquire: taskId={}, reuse={}, url={}, evicted={}",
        taskId,
        connection != null,
        url,
        discard.size());
    try {
      if (connection == null) {
        connection = WsConnection.openAsync(transport, url, module, opts, capacity);
        boolean rejected;
        synchronized (lock) {
          selected.connection = connection;
          rejected = closed || !entries.contains(selected);
          if (!rejected) ownedSockets.add(connection);
        }
        if (rejected) throw inactive();
        connection.onTermination(() -> terminated(selected));
      }
      WsConnection.TaskHandle handle = connection.attach(taskId, capacity);
      if (uplink) connection.claimBinaryUplink(taskId);
      if (downlink) connection.claimBinaryDownlink(taskId);
      Lease lease = new Lease(selected, token, connection, handle);
      synchronized (lock) {
        if (closed || !entries.contains(selected) || selected.owner != token) throw inactive();
      }
      return lease;
    } catch (RuntimeException | Error failure) {
      synchronized (lock) {
        entries.remove(selected);
        idle.remove(selected);
        selected.owner = null;
      }
      if (connection != null) {
        RuntimeException handshakeFailure = connection.getOpenFailure();
        connection.cancel();
        if (failure instanceof RuntimeException && handshakeFailure != null) {
          throw handshakeFailure;
        }
      }
      throw failure;
    }
  }

  private void terminated(Entry entry) {
    synchronized (lock) {
      ownedSockets.remove(entry.connection);
      entries.remove(entry);
      idle.remove(entry);
    }
  }

  private void retire(
      Entry entry, Object token, WsConnection connection, boolean reusable, boolean abort) {
    boolean returned = false;
    List<WsConnection> discard = new ArrayList<>();
    synchronized (lock) {
      // The unique lease token, not taskId, is the ownership guard.
      if (entry.owner != token) return;
      entry.owner = null;
      if (!closed
          && entries.contains(entry)
          && reusable
          && connection.isIdleEligible()
          && maxIdle > 0
          && keepAliveNanos > 0) {
        entry.returnedAt = System.nanoTime();
        idle.addLast(entry);
        returned = true;
        while (idle.size() > maxIdle) {
          Entry oldest = idle.removeFirst();
          entries.remove(oldest);
          discard.add(oldest.connection);
        }
        startExpiry();
      } else {
        entries.remove(entry);
        idle.remove(entry);
      }
    }
    log.debug(
        "ws pool retire: returnedToIdle={}, reusable={}, abort={}, evicted={}",
        returned,
        reusable,
        abort,
        discard.size());
    // No socket IO, reader joining, or application callback ever runs under the pool lock.
    for (WsConnection old : discard) old.close();
    if (!returned) {
      if (abort) connection.cancel();
      else connection.close();
    }
  }

  private void startExpiry() {
    if (expiry != null) return;
    expiry =
        Executors.newSingleThreadScheduledExecutor(
            runnable -> {
              Thread thread = new Thread(runnable, "dashscope-ws-pool-expiry");
              thread.setDaemon(true);
              return thread;
            });
    long interval = Math.max(1, Math.min(TimeUnit.SECONDS.toNanos(1), keepAliveNanos / 2));
    expiry.scheduleWithFixedDelay(this::expire, interval, interval, TimeUnit.NANOSECONDS);
  }

  private void expire() {
    List<WsConnection> discard = new ArrayList<>();
    synchronized (lock) {
      if (closed) return;
      long now = System.nanoTime();
      Iterator<Entry> iterator = idle.iterator();
      while (iterator.hasNext()) {
        Entry entry = iterator.next();
        if (now - entry.returnedAt >= keepAliveNanos || !entry.connection.isIdleEligible()) {
          iterator.remove();
          entries.remove(entry);
          discard.add(entry.connection);
        }
      }
    }
    if (!discard.isEmpty()) {
      log.debug("ws pool expiring {} idle connection(s)", discard.size());
    }
    for (WsConnection connection : discard) connection.close();
  }

  @Override
  public void close() {
    List<WsConnection> sockets = new ArrayList<>();
    ScheduledExecutorService scheduler;
    synchronized (lock) {
      if (closed) return;
      closed = true;
      scheduler = expiry;
      expiry = null;
      sockets.addAll(ownedSockets);
      ownedSockets.clear();
      entries.clear();
      idle.clear();
    }
    log.debug("ws pool closing {} connection(s)", sockets.size());
    if (scheduler != null) scheduler.shutdownNow();
    for (WsConnection connection : sockets) connection.close();
  }

  private static RuntimeException inactive() {
    return Errors.fromSdkErrorCode(
        SdkErrorCode.SDK_WS_ILLEGAL_STATE,
        Collections.singletonMap("detail", "WebSocket pool or lease is inactive"));
  }

  private static final class Entry {
    final Key key;
    volatile WsConnection connection;
    Object owner;
    long returnedAt;

    Entry(Key key) {
      this.key = key;
    }
  }

  /** Contains only effective handshake parameters, never historical task options/callbacks. */
  private static final class Key {
    final String url;
    final String module;
    final String apiKey;
    final String workspace;
    final Map<String, String> headers;
    final Duration ping;
    final Object httpIdentity;
    final Object onClose;
    final int capacity;

    Key(HttpTransport transport, String url, String module, RequestOptions options, int capacity) {
      this.url = new Request.Builder().url(url).build().url().toString();
      this.module = module == null ? "" : module;
      apiKey = options.getApiKey() == null ? transport.config().getApiKey() : options.getApiKey();
      workspace =
          options.getWorkspace() == null
              ? transport.config().getWorkspace()
              : options.getWorkspace();
      headers = new TreeMap<>();
      for (Map.Entry<String, String> header : options.getHeaders().entrySet()) {
        headers.put(header.getKey().toLowerCase(Locale.ROOT), header.getValue());
      }
      ping = transport.config().getWsPingInterval();
      httpIdentity = transport.wsClientIdentity();
      onClose = transport.config().getOnClose();
      this.capacity = capacity;
    }

    @Override
    public boolean equals(Object other) {
      if (!(other instanceof Key)) return false;
      Key key = (Key) other;
      return capacity == key.capacity
          && httpIdentity == key.httpIdentity
          && onClose == key.onClose
          && url.equals(key.url)
          && module.equals(key.module)
          && Objects.equals(apiKey, key.apiKey)
          && Objects.equals(workspace, key.workspace)
          && headers.equals(key.headers)
          && Objects.equals(ping, key.ping);
    }

    @Override
    public int hashCode() {
      // Never expose this private key (or credential/header strings) in diagnostics/toString.
      return Objects.hash(
          url,
          module,
          apiKey,
          workspace,
          headers,
          ping,
          capacity,
          System.identityHashCode(httpIdentity),
          System.identityHashCode(onClose));
    }
  }

  /** Lease synchronization covers ownership transitions, not blocking recv or awaitOpen. */
  public final class Lease implements TaskChannel {
    private final Entry entry;
    private final Object token;
    private final WsConnection connection;
    private final WsConnection.TaskHandle handle;
    private boolean active = true;
    private boolean finishedConsumed;
    private boolean uncertain;
    private int receivers;
    private int openWaiters;

    private Lease(
        Entry entry, Object token, WsConnection connection, WsConnection.TaskHandle handle) {
      this.entry = entry;
      this.token = token;
      this.connection = connection;
      this.handle = handle;
    }

    private void requireActive() {
      if (!active) throw inactive();
    }

    @Override
    public String taskId() {
      return handle.taskId();
    }

    @Override
    public WsConnectionInfo connectionInfo() {
      return handle.connectionInfo();
    }

    @Override
    public boolean isTerminalReceived() {
      return handle.isTerminalReceived();
    }

    @Override
    public TaskEvent terminalEvent() {
      return handle.terminalEvent();
    }

    @Override
    public void awaitOpen(Duration timeout) {
      synchronized (this) {
        requireActive();
        openWaiters++;
      }
      try {
        connection.awaitOpen(timeout);
        synchronized (this) {
          requireActive();
        }
      } catch (RuntimeException failure) {
        synchronized (this) {
          uncertain = true;
        }
        throw failure;
      } finally {
        synchronized (this) {
          openWaiters--;
        }
      }
    }

    @Override
    public synchronized void sendText(String json) {
      requireActive();
      try {
        handle.sendText(json);
      } catch (RuntimeException failure) {
        uncertain = true;
        throw failure;
      }
    }

    @Override
    public synchronized void sendBinary(ByteBuffer bytes) {
      requireActive();
      try {
        handle.sendBinary(bytes);
      } catch (RuntimeException failure) {
        uncertain = true;
        throw failure;
      }
    }

    @Override
    public synchronized void notifyTaskStarted(TaskEvent event, Consumer<WsTaskInfo> callback) {
      requireActive();
      handle.notifyTaskStarted(event, callback);
    }

    @Override
    public synchronized <T> void notifyLifecycle(T info, Consumer<T> callback) {
      requireActive();
      handle.notifyLifecycle(info, callback);
    }

    @Override
    public TaskEvent recv(Duration timeout) {
      synchronized (this) {
        if (!active) return TaskEvent.localClosed();
        receivers++;
      }
      TaskEvent event = null;
      boolean failed = true;
      try {
        event = handle.recv(timeout);
        // A nullable low-level timeout is still an uncertain outcome for physical reuse.
        failed = event == null;
        return event;
      } finally {
        synchronized (this) {
          receivers--;
          if (failed
              || (event != null
                  && event.getKind() != TaskEvent.Kind.TEXT
                  && event.getKind() != TaskEvent.Kind.BINARY)) uncertain = true;
          if (active && event != null && TaskProtocol.TASK_FINISHED.equals(event.getEvent()))
            finishedConsumed = true;
          if (event != null && TaskProtocol.TASK_FAILED.equals(event.getEvent())) uncertain = true;
        }
      }
    }

    private void end(boolean reuse, boolean abort) {
      boolean eligible;
      synchronized (this) {
        if (!active) return;
        active = false;
        eligible = reuse && finishedConsumed && !uncertain && receivers == 0 && openWaiters == 0;
        handle.deactivate();
      }
      retire(entry, token, connection, eligible, abort);
    }

    @Override
    public void release() {
      end(true, false);
    }

    @Override
    public void close() {
      end(false, false);
    }

    @Override
    public void cancel() {
      end(false, true);
    }
  }
}
