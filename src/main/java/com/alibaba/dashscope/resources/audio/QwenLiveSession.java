// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.audio;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.errors.Errors;
import com.alibaba.dashscope.errors.SdkErrorCode;
import com.alibaba.dashscope.errors.SdkException;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.RequestTags;
import com.alibaba.dashscope.transport.ws.ListenerDelivery;
import com.alibaba.dashscope.transport.ws.WsCallbacks;
import com.alibaba.dashscope.transport.ws.WsConnectionInfo;
import com.alibaba.dashscope.transport.ws.WsSession;
import com.alibaba.dashscope.types.audio.QwenLiveEvent;
import com.alibaba.dashscope.types.audio.QwenLiveParams;
import com.alibaba.dashscope.types.audio.QwenLiveSessionConfig;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Collections;
import java.util.Deque;
import java.util.Iterator;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;

/**
 * Qwen Live session (2.x {@code QwenLiveConversation} parity): JSON text frames distinguished by
 * {@code type}, audio base64-encoded, a single connection for the whole conversation.
 *
 * <p>Pull model — no SDK threads: OkHttp's reader enqueues events, {@link #events()} streams them
 * to the caller's blocking thread. User discipline is one send thread + one receive thread, {@code
 * finally close()}. Server {@code error} frames are delivered like any other event; a socket that
 * closes before {@code session.closed} fails the stream with an {@link
 * com.alibaba.dashscope.errors.ApiConnectionException}.
 *
 * <p>{@link #close()} is idempotent; the session cannot reconnect. Use {@link #awaitClosed} to wait
 * for the server's {@code session.closed} confirmation.
 */
@Slf4j
public final class QwenLiveSession implements AutoCloseable {
  public static final Duration DEFAULT_CLOSE_TIMEOUT = Duration.ofSeconds(20);

  private static final Duration CLOSE_ACK_GRACE = Duration.ofSeconds(2);

  // After session.closed the server may still push a trailing error before it closes the socket;
  // keep delivering for a bounded grace instead of dropping it.
  private static final long COMPLETION_DRAIN_GRACE_NANOS = TimeUnit.MILLISECONDS.toNanos(500);

  private static final String MODULE = "audio";
  private static final String EVENT_SESSION_CREATED = "session.created";
  private static final String EVENT_SESSION_CLOSED = "session.closed";

  private final HttpTransport transport;
  private final String url;
  private final RequestOptions options;
  private final Duration receiveTimeout;

  private final Object pumpLock = new Object();
  private final Deque<JsonNode> delivered = new ArrayDeque<>();
  private final Object sendLock = new Object();
  private final AtomicBoolean eventsClaimed = new AtomicBoolean(false);

  private volatile WebSocket socket;
  // Explicit close retains physical ownership until termination or forced abort (under pumpLock).
  private WebSocket closingSocket;
  private Listener listener;
  private QwenLiveListener businessListener;
  private volatile ListenerDelivery listenerDelivery;
  private boolean connectionBegan;
  private boolean pullClaimed;

  private volatile boolean terminal;
  private boolean locallyClosed;
  private volatile CountDownLatch closeCompletion;
  private volatile RuntimeException terminalFailure;
  private volatile boolean sessionClosed;
  private volatile boolean transportClosed;
  private long completionDrainDeadlineNanos;
  private volatile String sessionId;
  private volatile String closeReason;

  QwenLiveSession(
      HttpTransport transport, String url, QwenLiveParams params, RequestOptions options) {
    this.transport = transport;
    this.url = url;
    this.options = options == null ? RequestOptions.NONE : options;
    this.receiveTimeout =
        this.options.getTimeout() != null
            ? this.options.getTimeout()
            : transport.config().getTimeout();
  }

  /** Connects once; concurrent calls share the handshake, and a closed session cannot reconnect. */
  public void connect() {
    ListenerDelivery delivery = null;
    try {
      Listener attempt;
      WebSocket ws;
      synchronized (pumpLock) {
        if (terminal || (connectionBegan && socket == null)) {
          throw illegalState("QwenLiveSession is closed and cannot reconnect");
        }
        connectionBegan = true;
        delivery = listenerDelivery;
        if (socket != null) {
          attempt = listener;
          ws = socket;
        } else {
          String apiKey =
              options.getApiKey() != null ? options.getApiKey() : transport.config().getApiKey();
          if (apiKey == null || apiKey.isEmpty()) {
            throw Errors.fromSdkErrorCode(SdkErrorCode.SDK_INVALID_API_KEY);
          }
          String workspace =
              options.getWorkspace() != null
                  ? options.getWorkspace()
                  : transport.config().getWorkspace();
          Request.Builder builder =
              new Request.Builder()
                  .url(url)
                  .tag(RequestTags.NoRetry.class, RequestTags.NoRetry.INSTANCE)
                  .tag(RequestTags.Auth.class, new RequestTags.Auth(apiKey, workspace))
                  .tag(RequestTags.Module.class, new RequestTags.Module(MODULE));
          for (Map.Entry<String, String> e : options.getHeaders().entrySet()) {
            builder.header(e.getKey(), e.getValue());
          }
          OkHttpClient.Builder wsClientBuilder =
              transport
                  .okhttp()
                  .newBuilder()
                  .connectTimeout(connectTimeout())
                  .readTimeout(0, TimeUnit.MILLISECONDS)
                  .callTimeout(0, TimeUnit.MILLISECONDS);
          Duration pingInterval = transport.config().getWsPingInterval();
          if (pingInterval != null && !pingInterval.isZero() && !pingInterval.isNegative()) {
            wsClientBuilder.pingInterval(pingInterval);
          }
          attempt = new Listener();
          listener = attempt;
          // Publish under the same lock onOpen takes, even when newWebSocket schedules immediately.
          log.debug("Opening Qwen Live WebSocket: url={}", url);
          ws = wsClientBuilder.build().newWebSocket(builder.build(), attempt);
          socket = ws;
          WebSocket registered = ws;
          transport.registerWebSocket(registered, () -> closeTransport(false, registered));
        }
      }
      boolean opened;
      try {
        opened = attempt.openLatch.await(connectTimeout().toMillis(), TimeUnit.MILLISECONDS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        opened = attempt.openLatch.getCount() == 0;
        if (!opened) {
          attempt.terminate(
              Errors.connection(SdkErrorCode.SDK_CONNECTION_INTERRUPTED, "websocket connect", e),
              ws);
        }
      }
      RuntimeException failure = attempt.openFailure;
      if (failure == null && !opened) {
        failure =
            attempt.terminate(
                Errors.timeout(
                    SdkErrorCode.SDK_TIMEOUT,
                    "websocket handshake after " + connectTimeout(),
                    null),
                ws);
      }
      if (failure != null) {
        throw failure;
      }
      if (delivery == null) {
        synchronized (pumpLock) {
          if (socket != ws) {
            throw Errors.connection(
                SdkErrorCode.SDK_CONNECTION_ERROR, "websocket closed during connect", null);
          }
        }
      }
      // After a successful upgrade, even an immediate EOF or overflow belongs to the receiver.
      attempt.startDelivery();
    } catch (RuntimeException failure) {
      if (delivery != null) {
        delivery.fail(failure);
      }
      throw failure;
    }
  }

  /** Register once, before the first connect; listener and pull readers are mutually exclusive. */
  public void setListener(QwenLiveListener listener) {
    java.util.Objects.requireNonNull(listener, "listener");
    synchronized (pumpLock) {
      if (connectionBegan || locallyClosed || businessListener != null) {
        throw illegalState("listener must be registered once before the first connect");
      }
      if (pullClaimed) {
        throw illegalState("listener and pull readers are mutually exclusive");
      }
      businessListener = listener;
      listenerDelivery =
          new ListenerDelivery(
              "dashscope-live-listener",
              info -> invokeListener(() -> listener.onConnected(info)),
              listener::onComplete,
              listener::onError,
              () -> cleanupListener(true));
    }
  }

  /** Wait for the receive worker, its terminal callback and cleanup; self-await is illegal. */
  public boolean awaitCompletion(Duration timeout) {
    ListenerDelivery delivery = listenerDelivery;
    if (delivery == null) {
      throw illegalState("no listener registered");
    }
    if (timeout.isNegative()) {
      throw new IllegalArgumentException("timeout must not be negative");
    }
    long deadline = System.nanoTime() + timeout.toNanos();
    if (!delivery.awaitCompletion(Duration.ofNanos(Math.max(0, deadline - System.nanoTime())))) {
      return false;
    }
    CountDownLatch closing = closeCompletion;
    try {
      return closing == null
          || closing.await(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return false;
    }
  }

  private void cleanupListener(boolean abort) {
    WebSocket ws;
    synchronized (pumpLock) {
      if (locallyClosed) {
        // Explicit close owns the detached socket and its two-second session.close ACK grace.
        return;
      }
      ws = socket;
      socket = null;
      terminal = true;
      transportClosed = true;
      pumpLock.notifyAll();
      if (ws != null && listener.openLatch.getCount() > 0) {
        listener.terminate(
            Errors.connection(SdkErrorCode.SDK_CONNECTION_ERROR, "websocket listener failed", null),
            ws);
      }
    }
    if (ws != null && (abort || !ws.close(1000, "bye"))) {
      ws.cancel();
    }
  }

  private void invokeListener(Runnable callback) {
    try {
      callback.run();
    } catch (Throwable failure) {
      synchronized (pumpLock) {
        // A failure accepted by the pump must survive an exception from the active callback.
        if (terminalFailure != null) {
          throw terminalFailure;
        }
      }
      throw failure;
    }
  }

  private void receiveListener(ListenerDelivery delivery, QwenLiveListener target) {
    try {
      JsonNode frame;
      while ((frame = awaitEvent(true)) != null) {
        QwenLiveEvent event = QwenLiveEvent.from(frame);
        delivery.dispatch(() -> invokeListener(() -> target.onEvent(event)));
      }
    } catch (RuntimeException | Error failure) {
      delivery.fail(failure);
      throw failure;
    } finally {
      cleanupListener(false);
    }
  }

  /** session.update with the given configuration. */
  public void updateSession(QwenLiveSessionConfig config) {
    if (config == null) {
      throw new IllegalArgumentException("config must not be null");
    }
    ObjectNode frame = newEventFrame("session.update");
    frame.set(
        "session", JsonSupport.mapper().convertValue(config.toSessionMap(), ObjectNode.class));
    sendFrame(frame);
  }

  /** Appends PCM audio; base64-encoded on the wire. */
  public void appendAudio(byte[] audio) {
    if (audio == null) {
      throw new IllegalArgumentException("audio must not be null");
    }
    appendAudioBase64(Base64.getEncoder().encodeToString(audio));
  }

  /** Appends audio already base64-encoded. */
  public void appendAudioBase64(String audioBase64) {
    if (audioBase64 == null) {
      throw new IllegalArgumentException("audioBase64 must not be null");
    }
    ObjectNode frame = newEventFrame("session.input_audio.append");
    frame.put("audio", audioBase64);
    sendFrame(frame);
  }

  public void muteInputAudio() {
    sendFrame(newEventFrame("session.input_audio.mute"));
  }

  public void unmuteInputAudio() {
    sendFrame(newEventFrame("session.input_audio.unmute"));
  }

  /** Adds an instruction to the delegation's reply. */
  public void appendInstruction(String delegationId, String content) {
    appendInstruction(delegationId, null, content, null, null);
  }

  /** Adds an instruction placed on the session timeline. */
  public void appendInstruction(String delegationId, String content, Long startMs, Long endMs) {
    appendInstruction(delegationId, null, content, startMs, endMs);
  }

  /** Adds an instruction with an optional {@code task_id} and timeline range. */
  public void appendInstruction(
      String delegationId, String taskId, String content, Long startMs, Long endMs) {
    ObjectNode frame = delegationContentFrame("session.instruction.append", delegationId, content);
    if (taskId != null) {
      frame.put("task_id", taskId);
    }
    putTimeRange(frame, startMs, endMs);
    sendFrame(frame);
  }

  /** Adds thinking content to the delegation's reply. */
  public void appendThinking(String delegationId, String content) {
    appendThinking(delegationId, content, null, null);
  }

  /** Adds thinking content placed on the session timeline. */
  public void appendThinking(String delegationId, String content, Long startMs, Long endMs) {
    ObjectNode frame = delegationContentFrame("session.thinking.append", delegationId, content);
    putTimeRange(frame, startMs, endMs);
    sendFrame(frame);
  }

  /** Submits user text; no delegation is involved. */
  public void appendCommentary(String content) {
    appendCommentary(null, content, null, null, null);
  }

  /** Adds commentary content to the delegation's reply. */
  public void appendCommentary(String delegationId, String content) {
    appendCommentary(delegationId, content, null, null, null);
  }

  /** Full commentary form: task result or user text, optional error and timeline range. */
  public void appendCommentary(
      String delegationId, String content, JsonNode error, Long startMs, Long endMs) {
    if (content == null && error == null) {
      throw new IllegalArgumentException("content or error is required");
    }
    ObjectNode frame = newEventFrame("session.commentary.append");
    if (delegationId != null) {
      requireText(delegationId, "delegationId");
      frame.put("delegation_id", delegationId);
    }
    if (content != null) {
      frame.put("content", content);
    }
    if (error != null) {
      frame.set("error", error.deepCopy());
    }
    putTimeRange(frame, startMs, endMs);
    sendFrame(frame);
  }

  private ObjectNode delegationContentFrame(String type, String delegationId, String content) {
    requireText(delegationId, "delegationId");
    if (content == null) {
      throw new IllegalArgumentException("content must not be null");
    }
    ObjectNode frame = newEventFrame(type);
    frame.put("delegation_id", delegationId);
    frame.put("content", content);
    return frame;
  }

  private static void putTimeRange(ObjectNode frame, Long startMs, Long endMs) {
    if (startMs == null && endMs == null) {
      return;
    }
    if (startMs == null || endMs == null) {
      throw new IllegalArgumentException("start_ms and end_ms must be provided together");
    }
    if (startMs < 0 || endMs < startMs) {
      throw new IllegalArgumentException("end_ms must not precede start_ms");
    }
    frame.put("start_ms", startMs.longValue());
    frame.put("end_ms", endMs.longValue());
  }

  /** Creates a frontend conversation item (user text, frontend function output). */
  public void createItem(JsonNode item) {
    if (item == null) {
      throw new IllegalArgumentException("item must not be null");
    }
    ObjectNode frame = newEventFrame("session.item.create");
    frame.set("item", item.deepCopy());
    sendFrame(frame);
  }

  /** Adds backend input in responses mode; follow with {@link #createResponse()}. */
  public void createResponseItem(JsonNode item) {
    if (item == null) {
      throw new IllegalArgumentException("item must not be null");
    }
    ObjectNode frame = newEventFrame("response.item.create");
    frame.set("item", item.deepCopy());
    sendFrame(frame);
  }

  public void createResponse() {
    sendFrame(newEventFrame("response.create"));
  }

  /** Starts a backend task with an explicit Responses generation config. */
  public void createResponse(JsonNode response) {
    if (response == null) {
      throw new IllegalArgumentException("response must not be null");
    }
    ObjectNode frame = newEventFrame("response.create");
    frame.set("response", response.deepCopy());
    sendFrame(frame);
  }

  /** Low-level escape hatch: sends the frame verbatim. */
  public void sendEvent(ObjectNode frame) {
    if (frame == null) {
      throw new IllegalArgumentException("frame must not be null");
    }
    sendFrame(frame);
  }

  private void claimPullLocked() {
    if (businessListener != null) {
      throw illegalState("listener and pull readers are mutually exclusive");
    }
    pullClaimed = true;
  }

  /**
   * Raw event frames, delivered once and released after delivery (a consuming, single-use stream: a
   * second {@link #events()} call throws {@link SdkException}). Ends on {@code session.closed} or a
   * local close; an early disconnect raises {@link
   * com.alibaba.dashscope.errors.ApiConnectionException} mid-iteration. Server {@code error} frames
   * are delivered as ordinary events.
   */
  public Iterable<JsonNode> events() {
    synchronized (pumpLock) {
      claimPullLocked();
      if (!eventsClaimed.compareAndSet(false, true)) {
        throw illegalState("the Qwen Live event stream is single-use");
      }
    }
    final Iterator<JsonNode> iterator = new EventIterator();
    return () -> iterator;
  }

  /**
   * Typed view over {@link #events()}: the same single-use stream with each frame mapped to a
   * {@link QwenLiveEvent} (kind + typed accessors + raw escape hatch). The accessor selects pull
   * mode; calling {@code iterator()} claims {@link #events()}.
   */
  public Iterable<QwenLiveEvent> typedEvents() {
    synchronized (pumpLock) {
      claimPullLocked();
    }
    return () -> {
      final Iterator<JsonNode> raw = events().iterator();
      return new Iterator<QwenLiveEvent>() {

        @Override
        public boolean hasNext() {
          return raw.hasNext();
        }

        @Override
        public QwenLiveEvent next() {
          return QwenLiveEvent.from(raw.next());
        }
      };
    };
  }

  private final class EventIterator implements Iterator<JsonNode> {

    @Override
    public boolean hasNext() {
      return awaitEvent(false) != null;
    }

    @Override
    public JsonNode next() {
      JsonNode event = awaitEvent(true);
      if (event == null) {
        throw new NoSuchElementException();
      }
      return event;
    }
  }

  private JsonNode awaitEvent(boolean remove) {
    long deadline = System.nanoTime() + receiveTimeout.toNanos();
    synchronized (pumpLock) {
      while (true) {
        if (!delivered.isEmpty()) {
          return remove ? delivered.removeFirst() : delivered.peekFirst();
        }
        if (terminalFailure != null) {
          throw terminalFailure;
        }
        if (terminal) {
          return null;
        }
        if (completionDrainDeadlineNanos != 0) {
          if (System.nanoTime() >= completionDrainDeadlineNanos) {
            terminal = true;
            return null;
          }
          awaitInbound(completionDrainDeadlineNanos, false);
        } else {
          awaitInbound(deadline, true);
        }
      }
    }
  }

  public String getSessionId() {
    return sessionId;
  }

  /** Reason carried by the server's {@code session.closed}; null until it arrives. */
  public String getCloseReason() {
    return closeReason;
  }

  /** true after a local close, {@code session.closed}, or a terminal transport failure. */
  public boolean isClosed() {
    synchronized (pumpLock) {
      return terminal || sessionClosed;
    }
  }

  /** Waits for the server's {@code session.closed}; false on timeout or disconnect. */
  public boolean awaitClosed() {
    return awaitClosed(DEFAULT_CLOSE_TIMEOUT);
  }

  public boolean awaitClosed(Duration timeout) {
    if (timeout == null || timeout.isNegative()) {
      throw new IllegalArgumentException("timeout must not be negative");
    }
    long deadline = System.nanoTime() + timeout.toNanos();
    synchronized (pumpLock) {
      while (!sessionClosed) {
        if (transportClosed && !sessionClosed) {
          return false;
        }
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0) {
          return false;
        }
        try {
          TimeUnit.NANOSECONDS.timedWait(pumpLock, remaining);
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          return sessionClosed;
        }
      }
      return true;
    }
  }

  /** Idempotent; sends {@code session.close} and cannot reconnect afterwards. */
  @Override
  public void close() {
    closeTransport(false);
  }

  /** Immediately abort without session.close or waiting for session.closed. */
  public void forceClose() {
    closeTransport(true);
  }

  private void closeTransport(boolean force) {
    closeTransport(force, null);
  }

  private void closeTransport(boolean force, WebSocket registered) {
    WebSocket ws;
    CountDownLatch closing;
    synchronized (pumpLock) {
      if (registered != null && socket != registered) {
        // Root shutdown owns this physical socket, not just the session's current publication.
        abortSocketLocked(registered);
        return;
      }
      if (locallyClosed) {
        if (force && closingSocket != null) {
          abortSocketLocked(closingSocket);
        }
        return;
      }
      locallyClosed = true;
      // Publish the first close's progress before cancel can let the receiver finish.
      closing = new CountDownLatch(1);
      closeCompletion = closing;
      // Do not suppress a failure already reserved by the pump.
      if (listenerDelivery != null && terminalFailure == null) {
        listenerDelivery.cancel();
      }
      terminal = true;
      ws = socket;
      socket = null;
      closingSocket = ws;
      pumpLock.notifyAll();
    }
    try {
      if (ws != null) {
        if (listener != null && listener.openLatch.getCount() > 0) {
          listener.terminate(
              Errors.connection(
                  SdkErrorCode.SDK_CONNECTION_ERROR, "websocket closed during connect", null),
              ws);
        } else if (force) {
          synchronized (pumpLock) {
            abortSocketLocked(ws);
          }
        } else {
          synchronized (pumpLock) {
            if (closingSocket == ws) {
              try {
                ws.send(newEventFrame("session.close").toString());
              } catch (RuntimeException ignored) {
                // A failing socket must not turn close() into a throw; the handshake still runs.
              }
            }
          }
          // The production gateway drops session.closed once the WS close handshake starts, so
          // give the confirmation a bounded grace window before closing the transport.
          awaitCloseAck();
          synchronized (pumpLock) {
            // Serialize with forceClose: an aborted close owner must never send graceful WS Close.
            if (closingSocket == ws && !transportClosed && !ws.close(1000, "bye")) {
              ws.cancel();
            }
          }
        }
      }
    } finally {
      closing.countDown();
    }
  }

  private void abortSocketLocked(WebSocket ws) {
    if (closingSocket == ws) {
      closingSocket = null;
    }
    transportClosed = true;
    ws.cancel();
    // Wake the ACK waiter, but leave its closeCompletion latch with the original close caller.
    pumpLock.notifyAll();
  }

  private void awaitCloseAck() {
    long deadline = System.nanoTime() + CLOSE_ACK_GRACE.toNanos();
    synchronized (pumpLock) {
      while (!sessionClosed && !transportClosed) {
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0) {
          return;
        }
        try {
          TimeUnit.NANOSECONDS.timedWait(pumpLock, remaining);
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          return;
        }
      }
    }
  }

  private ObjectNode newEventFrame(String type) {
    ObjectNode frame = JsonSupport.mapper().createObjectNode();
    frame.put("event_id", newEventId());
    frame.put("type", type);
    return frame;
  }

  private static String newEventId() {
    return "event_" + UUID.randomUUID().toString().replace("-", "");
  }

  private void sendFrame(ObjectNode frame) {
    if (!frame.has("event_id")) {
      frame.put("event_id", newEventId());
    }
    WebSocket ws = socket;
    synchronized (sendLock) {
      synchronized (pumpLock) {
        if (terminalFailure != null) {
          throw terminalFailure;
        }
        if (ws == null
            || terminal
            || sessionClosed
            || socket != ws
            || listener.openLatch.getCount() > 0) {
          throw illegalState("session not connected");
        }
        String payload = frame.toString();
        try {
          if (!ws.send(payload)) {
            throw Errors.fromSdkErrorCode(SdkErrorCode.SDK_WS_UPSTREAM_QUEUE_FULL);
          }
        } catch (RuntimeException failure) {
          if (listenerDelivery != null) {
            // Reserve the failure and abort this socket before the receiver or close can race it.
            terminalFailure = failure;
            terminal = true;
            transportClosed = true;
            delivered.clear();
            ws.cancel();
            socket = null;
            pumpLock.notifyAll();
          }
          throw failure;
        }
        String type = frame.path("type").asText();
        if ("session.input_audio.append".equals(type)) {
          log.debug("live send media: type={}, chars={}", type, payload.length());
        } else {
          log.debug("live send text: {}", WsSession.abbreviateFrame(payload));
        }
      }
    }
  }

  private Duration connectTimeout() {
    return options.getTimeout() != null ? options.getTimeout() : WsSession.DEFAULT_CONNECT_TIMEOUT;
  }

  private void offerInbound(JsonNode event, RuntimeException failure, boolean closed) {
    synchronized (pumpLock) {
      // A transport callback can follow a local close or another terminal error. Always record
      // it and wake awaitClosed(), without replacing the original stream outcome.
      if (closed) {
        transportClosed = true;
      }
      boolean closeAck =
          failure == null && !closed && EVENT_SESSION_CLOSED.equals(event.path("type").asText());
      if (closeAck) {
        boolean alreadyClosed = sessionClosed;
        // Keep acknowledgement metadata even after a prior terminal outcome or queue overflow.
        record(event);
        if (alreadyClosed) {
          // A duplicate confirmation updates metadata only; it never resumes the stream.
          pumpLock.notifyAll();
          return;
        }
      }
      boolean wasTerminal = terminal;
      if (wasTerminal) {
        pumpLock.notifyAll();
        return;
      }
      if (failure != null) {
        if (!locallyClosed) {
          terminalFailure = failure;
        }
        terminal = true;
      } else if (closed) {
        terminal = true;
        if (!locallyClosed && !sessionClosed) {
          terminalFailure =
              Errors.connection(
                  SdkErrorCode.SDK_CONNECTION_ERROR,
                  "websocket closed before session.closed",
                  null);
        }
      } else {
        Integer capacity = options.getWsQueueCapacity();
        // Pull historically drains a full queue followed by the ACK; listeners stay bounded.
        boolean enforceCapacity = !closeAck || businessListener != null;
        if (enforceCapacity && capacity != null && capacity > 0 && delivered.size() >= capacity) {
          delivered.clear();
          terminal = true;
          terminalFailure = Errors.fromSdkErrorCode(SdkErrorCode.SDK_WS_QUEUE_CAPACITY_EXCEEDED);
        } else {
          if (!closeAck) {
            record(event);
          }
          delivered.addLast(event);
        }
      }
      if (terminalFailure != null && socket != null) {
        socket.cancel();
        socket = null;
      }
      pumpLock.notifyAll();
    }
  }

  private void record(JsonNode event) {
    String type = event.path("type").asText();
    if (EVENT_SESSION_CREATED.equals(type)) {
      sessionId = event.path("session").path("id").asText(null);
    } else if (EVENT_SESSION_CLOSED.equals(type)) {
      closeReason = event.path("reason").asText(null);
      if (!sessionClosed) {
        completionDrainDeadlineNanos = System.nanoTime() + COMPLETION_DRAIN_GRACE_NANOS;
      }
      sessionClosed = true;
    }
  }

  private void awaitInbound(long deadline, boolean failOnTimeout) {
    long remaining = deadline - System.nanoTime();
    if (remaining <= 0) {
      if (failOnTimeout) {
        throw Errors.timeout(SdkErrorCode.SDK_TIMEOUT, "waiting for Qwen Live event", null);
      }
      return;
    }
    try {
      TimeUnit.NANOSECONDS.timedWait(pumpLock, remaining);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw Errors.connection(
          SdkErrorCode.SDK_CONNECTION_INTERRUPTED, "waiting for Qwen Live event", e);
    }
  }

  private static void requireText(String value, String field) {
    if (value == null || value.trim().isEmpty()) {
      throw new IllegalArgumentException(field + " must not be blank");
    }
  }

  private static SdkException illegalState(String detail) {
    return Errors.fromSdkErrorCode(
        SdkErrorCode.SDK_WS_ILLEGAL_STATE, Collections.singletonMap("detail", detail));
  }

  private final class Listener extends WebSocketListener {
    private final CountDownLatch openLatch = new CountDownLatch(1);
    private final WsCallbacks callbacks = new WsCallbacks(options, transport.config().getOnClose());
    private final ListenerDelivery delivery = listenerDelivery;
    private final QwenLiveListener target = businessListener;
    private boolean deliveryStarted;
    private RuntimeException openFailure;

    synchronized void startDelivery() {
      if (delivery != null && !deliveryStarted) {
        deliveryStarted = true;
        delivery.start(callbacks.getConnectionInfo(), () -> receiveListener(delivery, target));
      }
    }

    @Override
    public void onOpen(WebSocket webSocket, Response response) {
      synchronized (pumpLock) {
        if (socket == webSocket) {
          callbacks.connected(response);
          WsConnectionInfo info = callbacks.getConnectionInfo();
          log.info(
              "WebSocket connected: url={}, status={}, requestId={}, handshakeMs={}",
              info.getUrl(),
              info.getStatusCode(),
              info.getRequestId(),
              info.getHandshakeDuration().toMillis());
          openLatch.countDown();
        } else {
          webSocket.cancel();
        }
      }
    }

    @Override
    public void onMessage(WebSocket webSocket, String text) {
      JsonNode event;
      try {
        event = JsonSupport.readTree(text);
      } catch (RuntimeException e) {
        log.debug("live recv text: {}", WsSession.abbreviateFrame(text));
        offerInbound(null, e, false);
        return;
      }
      String type = event.path("type").asText();
      if ("session.output_audio.delta".equals(type)) {
        log.debug("live recv media: type={}, chars={}", type, text.length());
      } else {
        log.debug("live recv text: {}", WsSession.abbreviateFrame(text));
      }
      offerInbound(event, null, false);
    }

    @Override
    public void onClosing(WebSocket webSocket, int code, String reason) {
      log.debug("live closing: code={}, reason={}, sessionId={}", code, reason, sessionId);
      callbacks.closing(code, reason);
      webSocket.close(code == 1005 ? 1000 : code, reason);
      terminate(
          Errors.connection(
              SdkErrorCode.SDK_CONNECTION_ERROR, "websocket closed during connect", null),
          webSocket);
      clearSocket(webSocket);
      offerInbound(null, null, true);
    }

    @Override
    public void onClosed(WebSocket webSocket, int code, String reason) {
      log.debug("live closed: code={}, reason={}, sessionId={}", code, reason, sessionId);
      synchronized (pumpLock) {
        // Early termination cannot remove ownership before connect publishes and registers it.
        transport.unregisterWebSocket(webSocket);
        if (closingSocket == webSocket) {
          closingSocket = null;
        }
      }
      callbacks.closed(code, reason);
      terminate(
          Errors.connection(
              SdkErrorCode.SDK_CONNECTION_ERROR, "websocket closed during connect", null),
          webSocket);
      clearSocket(webSocket);
      offerInbound(null, null, true);
    }

    @Override
    public void onFailure(WebSocket webSocket, Throwable t, Response response) {
      RuntimeException mapped = WsSession.mapFailure(t, response);
      log.warn(
          "live failure: {}, httpStatus={}, sessionId={}",
          mapped.getMessage(),
          response == null ? "none" : response.code(),
          sessionId);
      synchronized (pumpLock) {
        // Early termination cannot remove ownership before connect publishes and registers it.
        transport.unregisterWebSocket(webSocket);
        if (closingSocket == webSocket) {
          closingSocket = null;
        }
      }
      callbacks.failed(mapped);
      terminate(mapped, webSocket);
      clearSocket(webSocket);
      offerInbound(null, mapped, true);
    }

    RuntimeException terminate(RuntimeException candidate, WebSocket ws) {
      synchronized (pumpLock) {
        if (openLatch.getCount() == 0) {
          return openFailure;
        }
        if (openFailure == null) {
          openFailure = candidate;
        }
        openLatch.countDown();
        if (socket == ws) {
          socket = null;
        }
        ws.cancel();
        return openFailure;
      }
    }

    private void clearSocket(WebSocket webSocket) {
      synchronized (pumpLock) {
        if (socket == webSocket) {
          socket = null;
        }
      }
    }
  }
}
