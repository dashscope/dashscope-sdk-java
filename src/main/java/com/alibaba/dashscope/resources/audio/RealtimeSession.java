// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.audio;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.errors.ApiConnectionException;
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
import com.alibaba.dashscope.types.audio.RealtimeEvent;
import com.alibaba.dashscope.types.audio.RealtimeParams;
import com.alibaba.dashscope.types.audio.UpdateSessionParams;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Collections;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.extern.slf4j.Slf4j;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;

/**
 * Realtime session (audio design §1.3): OpenAI-Realtime-style protocol — pure JSON text frames
 * distinguished by {@code type}, audio base64-encoded (a protocol limitation; ~33% size overhead,
 * prefer the task protocol for heavy traffic), no {@code task_id}, so every session owns a
 * dedicated socket and cannot share a {@code WsConnection}.
 *
 * <p>Pull model — no SDK threads: OkHttp's reader enqueues events, {@link #events()} streams them
 * to the caller's blocking thread, consuming each frame after delivery. User discipline is one send
 * thread + one receive thread, {@code finally close()}.
 *
 * <p>{@link #close()} is idempotent and the session may re-{@link #connect()} afterwards; a
 * generation counter drops late frames from a previous socket so stale events never leak into the
 * new generation (2.x omni parity). {@link #endSession()} is supported only by the livetranslate
 * dialects; omni and qwen_audio sessions end with {@link #close()}.
 */
@Slf4j
public final class RealtimeSession implements AutoCloseable {
  /** Default wait bound for {@code session.finished} after {@code session.finish} (2.x parity). */
  public static final Duration DEFAULT_END_SESSION_TIMEOUT = Duration.ofSeconds(20);

  // After session.finished the server may still push a trailing error (e.g. output moderation)
  // before it closes the socket; keep delivering for a bounded grace instead of dropping it.
  private static final long COMPLETION_DRAIN_GRACE_NANOS = TimeUnit.MILLISECONDS.toNanos(500);

  private static final String MODULE = "audio";

  private final HttpTransport transport;
  private final String url;
  private final RealtimeParams params;
  private final RequestOptions options;
  private final Duration receiveTimeout;
  private final RealtimeDialect dialect;

  private final Object pumpLock = new Object();
  private final Deque<JsonNode> delivered = new ArrayDeque<>();
  private final Deque<String> pendingResponses = new ArrayDeque<>();
  private final Object sendLock = new Object();
  private final AtomicInteger generation = new AtomicInteger(0);
  private final AtomicBoolean eventsClaimed = new AtomicBoolean(false);

  private volatile WebSocket socket;
  private WebSocket closingSocket;
  private int closingGeneration;
  private Listener connectionListener;
  private RealtimeListener businessListener;
  private volatile ListenerDelivery listenerDelivery;
  private volatile ListenerClose listenerClose;
  private boolean connectionBegan;
  private boolean pullClaimed;

  private volatile boolean terminal;
  private boolean locallyClosed;
  private volatile RuntimeException terminalFailure;
  private volatile boolean sawCompletion;
  private volatile boolean sessionFinished;
  private boolean responseActive;
  private boolean finishRequested;
  private long completionDrainDeadlineNanos;
  private volatile String sessionId;
  private volatile String lastResponseId;
  private volatile long responseCreateNanos = -1;
  private volatile Duration firstAudioDelay;
  private volatile Duration firstTextDelay;

  RealtimeSession(
      HttpTransport transport, String url, RealtimeParams params, RequestOptions options) {
    this.transport = transport;
    this.url = url;
    this.params = params;
    this.options = options == null ? RequestOptions.NONE : options;
    this.receiveTimeout =
        this.options.getTimeout() != null
            ? this.options.getTimeout()
            : transport.config().getTimeout();
    this.dialect = RealtimeDialect.fromModel(params.getModel());
  }

  /**
   * (Re)connects the session. Idempotent while a socket is open (2.x omni parity); after {@link
   * #close()} it opens a fresh generation and drops everything buffered from the old one. The
   * handshake wait runs outside the session monitor so {@link #close()} can always take the monitor
   * promptly and cancel a still-connecting socket. Concurrent calls await the same handshake. In
   * listener mode, wait for {@link #awaitCompletion(Duration)} before reconnecting.
   */
  public void connect() {
    ListenerDelivery delivery = null;
    try {
      Listener attempt;
      WebSocket ws;
      synchronized (this) {
        if (socket != null) {
          attempt = connectionListener;
          ws = socket;
          delivery = attempt.delivery;
        } else {
          if (businessListener != null && (connectionBegan || terminal)) {
            try {
              if (!listenerDelivery.awaitCompletion(Duration.ZERO)) {
                throw illegalState("previous listener receiver has not finished");
              }
            } catch (IllegalStateException e) {
              throw illegalState("listener receiver cannot reconnect itself");
            }
            listenerDelivery = newListenerDelivery(generation.get() + 1, businessListener);
          }
          connectionBegan = true;
          delivery = listenerDelivery;
          int gen;
          synchronized (pumpLock) {
            gen = generation.incrementAndGet();
            pumpLock.notifyAll();
            delivered.clear();
            terminal = false;
            locallyClosed = false;
            terminalFailure = null;
            sawCompletion = false;
            sessionFinished = false;
            responseActive = false;
            finishRequested = false;
            completionDrainDeadlineNanos = 0;
            pendingResponses.clear();
            eventsClaimed.set(false);
          }
          sessionId = null;
          lastResponseId = null;
          responseCreateNanos = -1;
          firstAudioDelay = null;
          firstTextDelay = null;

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
          attempt = new Listener(gen);
          connectionListener = attempt;
          // VAD silence must not inherit the HTTP read/call deadlines.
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
          OkHttpClient wsClient = wsClientBuilder.build();
          log.debug("Opening realtime WebSocket: url={}, model={}", url, params.getModel());
          ws = wsClient.newWebSocket(builder.build(), attempt);
          socket = ws;
          WebSocket registered = ws;
          transport.registerWebSocket(registered, () -> closeRegisteredSocket(registered));
        }
      }

      // Await outside the monitor so close() can cancel an in-flight handshake promptly.
      boolean opened;
      try {
        opened = attempt.openLatch.await(connectTimeout().toMillis(), TimeUnit.MILLISECONDS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        // An interrupt after a completed handshake must not cancel the live socket.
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
        synchronized (this) {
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
  public void setListener(RealtimeListener listener) {
    java.util.Objects.requireNonNull(listener, "listener");
    synchronized (this) {
      synchronized (pumpLock) {
        if (connectionBegan || locallyClosed || businessListener != null) {
          throw illegalState("listener must be registered once before the first connect");
        }
        if (pullClaimed) {
          throw illegalState("listener and pull readers are mutually exclusive");
        }
        businessListener = listener;
        listenerDelivery = newListenerDelivery(generation.get() + 1, listener);
      }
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
    ListenerClose closing = listenerClose;
    try {
      return closing == null
          || closing.delivery != delivery
          || closing.finished.await(
              Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return false;
    }
  }

  private ListenerDelivery newListenerDelivery(int gen, RealtimeListener target) {
    return new ListenerDelivery(
        "dashscope-realtime-listener",
        info -> invokeListener(gen, () -> target.onConnected(info)),
        target::onComplete,
        target::onError,
        () -> cleanupListener(gen, true));
  }

  private void invokeListener(int gen, Runnable callback) {
    try {
      callback.run();
    } catch (Throwable failure) {
      synchronized (pumpLock) {
        if (gen == generation.get()) {
          if (terminalFailure != null) {
            throw terminalFailure;
          }
          if (!locallyClosed) {
            // endSession must see failure before cleanup clears outstanding response.create calls.
            terminalFailure =
                failure instanceof RuntimeException
                    ? (RuntimeException) failure
                    : new IllegalStateException("Listener callback failed", failure);
            terminal = true;
          }
        }
      }
      // ListenerDelivery receives the original Throwable, even for an undeclared checked cause.
      throw failure;
    }
  }

  private void cleanupListener(int gen, boolean abort) {
    WebSocket ws;
    synchronized (this) {
      if (gen != generation.get()) {
        return;
      }
      ws = socket;
      socket = null;
      synchronized (pumpLock) {
        pendingResponses.clear();
        terminal = true;
        pumpLock.notifyAll();
      }
      if (ws != null && connectionListener.openLatch.getCount() > 0) {
        connectionListener.terminate(
            Errors.connection(SdkErrorCode.SDK_CONNECTION_ERROR, "websocket listener failed", null),
            ws);
      }
    }
    if (ws != null) {
      if (abort || !ws.close(1000, "bye")) {
        ws.cancel();
      }
    }
  }

  private void receiveListener(int gen, ListenerDelivery delivery, RealtimeListener target) {
    try {
      JsonNode frame;
      while ((frame = awaitEvent(gen, true)) != null) {
        RealtimeEvent event = RealtimeEvent.from(frame);
        delivery.dispatch(() -> invokeListener(gen, () -> target.onEvent(event)));
      }
    } catch (RuntimeException | Error failure) {
      Throwable reported = failure;
      synchronized (pumpLock) {
        if (gen == generation.get()) {
          if (terminalFailure != null) {
            reported = terminalFailure;
          } else if (!locallyClosed) {
            terminalFailure =
                failure instanceof RuntimeException
                    ? (RuntimeException) failure
                    : new IllegalStateException("Listener receiver failed", failure);
            terminal = true;
          }
        }
      }
      delivery.fail(reported);
      throw failure;
    } finally {
      cleanupListener(gen, false);
    }
  }

  private void claimPull() {
    synchronized (pumpLock) {
      if (businessListener != null) {
        throw illegalState("listener and pull readers are mutually exclusive");
      }
      pullClaimed = true;
    }
  }

  /** session.update with the given configuration (only set fields are serialized). */
  public void updateSession(UpdateSessionParams update) {
    if (update == null) {
      throw new IllegalArgumentException("update must not be null");
    }
    ObjectNode frame = newEventFrame("session.update");
    frame.set(
        "session",
        dialect.mapSession(
            JsonSupport.mapper().convertValue(update.toSessionMap(), ObjectNode.class)));
    sendFrame(frame);
  }

  /** Appends PCM audio; base64-encoded on the wire (protocol limitation). */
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
    ObjectNode frame = newEventFrame("input_audio_buffer.append");
    frame.put("audio", audioBase64);
    sendFrame(frame);
  }

  /** Appends one image frame of the video input; base64-encoded on the wire. */
  public void appendImage(byte[] image) {
    ObjectNode frame = newEventFrame("input_image_buffer.append");
    frame.put("image", Base64.getEncoder().encodeToString(image));
    sendFrame(frame);
  }

  /** Commits the audio buffered so far (not needed in server-VAD mode). */
  public void commit() {
    sendFrame(newEventFrame("input_audio_buffer.commit"));
  }

  /** Clears the audio buffered so far. */
  public void clearAppendedAudio() {
    sendFrame(newEventFrame("input_audio_buffer.clear"));
  }

  /** Creates a conversation item. */
  public void createItem(JsonNode item) {
    ObjectNode frame = newEventFrame("conversation.item.create");
    frame.set("item", item);
    sendFrame(frame);
  }

  /**
   * response.create with no overrides.
   *
   * <p>Completion tracking pairs each server {@code response.created} with the oldest pending
   * client {@code response.create} (the protocol carries no correlation id). Mixing manual
   * response.create with server-VAD on the Omni 3.8 dialect can therefore mis-attribute a
   * server-initiated response to a still-pending client request; prefer one initiation mode per
   * session.
   */
  public void createResponse() {
    ObjectNode frame = newEventFrame("response.create");
    if (dialect == RealtimeDialect.QWEN_AUDIO) {
      frame.putObject("response");
    }
    sendFrame(frame);
  }

  /**
   * response.create with overrides; {@code instructions} is always carried (JSON null when not
   * given, 2.x parity), {@code modalities} only when non-null.
   */
  public void createResponse(String instructions, List<String> modalities) {
    ObjectNode frame = newEventFrame("response.create");
    ObjectNode response = frame.putObject("response");
    if (instructions != null) {
      response.put("instructions", instructions);
    } else {
      response.putNull("instructions");
    }
    if (modalities != null) {
      response.set("modalities", JsonSupport.mapper().valueToTree(modalities));
    }
    sendFrame(frame);
  }

  /** Cancels the in-flight response. */
  public void cancelResponse() {
    sendFrame(newEventFrame("response.cancel"));
  }

  /**
   * Sends session.finish without waiting (livetranslate only); see {@link #endSession(Duration)}.
   */
  public void endSessionAsync() {
    sendFrame(finishFrame());
  }

  private ObjectNode finishFrame() {
    if (dialect != RealtimeDialect.LIVETRANSLATE && dialect != RealtimeDialect.LIVETRANSLATE_V38) {
      throw new UnsupportedOperationException(
          "endSession is not supported by the "
              + dialect
              + " dialect (model "
              + params.getModel()
              + "); use close() to end the session");
    }
    return newEventFrame("session.finish");
  }

  /** Sends session.finish and waits for completion with the default timeout. */
  public void endSession() {
    endSession(DEFAULT_END_SESSION_TIMEOUT);
  }

  /**
   * Sends session.finish and waits for session.finished. Only the livetranslate dialects define a
   * finish verb; omni and qwen_audio sessions end with {@link #close()} and throw {@link
   * UnsupportedOperationException} here.
   */
  public void endSession(Duration timeout) {
    if (timeout.isNegative()) {
      throw new IllegalArgumentException("timeout must not be negative");
    }
    long timeoutNanos = timeout.toNanos();
    int gen = sendFrame(finishFrame());
    try {
      awaitEndSession(gen, System.nanoTime() + timeoutNanos);
    } catch (ApiConnectionException failure) {
      synchronized (this) {
        synchronized (pumpLock) {
          if (gen == generation.get() && !terminal && !isSessionComplete()) {
            failListenerLocked(failure);
          }
        }
      }
      throw failure;
    }
  }

  private void awaitEndSession(int gen, long deadline) {
    synchronized (pumpLock) {
      while (true) {
        if (gen != generation.get()) {
          throw illegalState("session reconnected while waiting for completion");
        }
        if (terminalFailure != null) {
          throw terminalFailure;
        }
        if (locallyClosed) {
          throw Errors.connection(
              SdkErrorCode.SDK_CONNECTION_ERROR,
              "session closed while waiting for completion",
              null);
        }
        if (isSessionComplete()) {
          return;
        }
        if (terminal) {
          throw Errors.connection(
              SdkErrorCode.SDK_CONNECTION_ERROR,
              "websocket closed before session completion",
              null);
        }
        awaitInbound(deadline, "waiting for session completion");
      }
    }
  }

  /**
   * Raw event frames, delivered once and released after delivery (a consuming, single-use stream: a
   * second {@code iterator()} throws {@link SdkException}; the claim resets on {@link #connect()});
   * ends on session.finished (after a bounded grace that still delivers a trailing server error) or
   * a socket close after completion. A local {@link #close()} stops the transport but leaves
   * already buffered events readable until drained — an early disconnect raises {@link
   * ApiConnectionException} mid-iteration, a transport failure raises its mapped exception, and a
   * gap longer than the effective receive timeout ({@code RequestOptions.timeout}, else the client
   * timeout) raises {@link com.alibaba.dashscope.errors.ApiTimeoutException} — long server-VAD
   * silence therefore needs an explicit longer timeout. Server {@code error}-type frames are
   * delivered as ordinary events.
   */
  public Iterable<JsonNode> events() {
    claimPull();
    return () -> {
      final int gen;
      synchronized (pumpLock) {
        gen = generation.get();
        if (!eventsClaimed.compareAndSet(false, true)) {
          throw illegalState("the realtime event stream is single-use");
        }
      }
      return new Iterator<JsonNode>() {

        @Override
        public boolean hasNext() {
          return awaitEvent(gen, false) != null;
        }

        @Override
        public JsonNode next() {
          JsonNode event = awaitEvent(gen, true);
          if (event == null) {
            throw new NoSuchElementException();
          }
          return event;
        }
      };
    };
  }

  private JsonNode awaitEvent(int gen, boolean remove) {
    long deadline = System.nanoTime() + receiveTimeout.toNanos();
    synchronized (pumpLock) {
      while (gen == generation.get()) {
        if (!delivered.isEmpty()) {
          return remove ? delivered.removeFirst() : delivered.peekFirst();
        }
        if (terminalFailure != null) {
          throw terminalFailure;
        }
        if (terminal) {
          break;
        }
        if (completionDrainDeadlineNanos != 0) {
          if (System.nanoTime() >= completionDrainDeadlineNanos) {
            terminal = true;
            break;
          }
          awaitInbound(completionDrainDeadlineNanos, "waiting for realtime event", false);
        } else {
          awaitInbound(deadline, "waiting for realtime event");
        }
      }
      return null;
    }
  }

  /**
   * Typed view over {@link #events()}: the same single-use stream with each frame mapped to a
   * {@link RealtimeEvent} (kind + typed accessors + raw escape hatch). Claiming this stream claims
   * {@link #events()} too — use one or the other.
   */
  public Iterable<RealtimeEvent> typedEvents() {
    final Iterable<JsonNode> frames = events();
    return () -> {
      final Iterator<JsonNode> raw = frames.iterator();
      return new Iterator<RealtimeEvent>() {

        @Override
        public boolean hasNext() {
          return raw.hasNext();
        }

        @Override
        public RealtimeEvent next() {
          return RealtimeEvent.from(raw.next());
        }
      };
    };
  }

  /** Low-level escape hatch: sends the frame verbatim, auto-adding {@code event_id} if absent. */
  public void sendEvent(ObjectNode frame) {
    if (!frame.has("event_id")) {
      frame.put("event_id", newEventId());
    }
    sendFrame(frame);
  }

  public String getSessionId() {
    return sessionId;
  }

  public String getLastResponseId() {
    return lastResponseId;
  }

  /** response.created to first response.audio.delta; null until both happened. */
  public Duration getFirstAudioDelay() {
    return firstAudioDelay;
  }

  /**
   * response.created to first response.audio_transcript.delta (output-audio transcription);
   * response.text.delta is not counted, so text-only responses leave this null.
   */
  public Duration getFirstTextDelay() {
    return firstTextDelay;
  }

  RealtimeDialect getDialect() {
    return dialect;
  }

  /**
   * Idempotent; the session may be re-{@link #connect()}ed afterwards. The handshake wait in {@link
   * #connect()} runs outside this monitor, so this call always takes it promptly; a socket whose
   * handshake is still in flight is cancelled, failing that connect fast instead of blocking here
   * for the whole connect timeout (2.x c891540 parity: okhttp's close alone does not abort an
   * in-flight handshake).
   */
  @Override
  public void close() {
    closeTransport(false);
  }

  /** Immediately abort the current transport without a WebSocket Close handshake. */
  public void forceClose() {
    closeTransport(true);
  }

  private void closeRegisteredSocket(WebSocket registered) {
    synchronized (this) {
      if (socket == registered) {
        closeTransport(false);
      } else {
        // An old generation may still be waiting for its physical Close handshake to finish.
        registered.cancel();
      }
    }
  }

  private void closeTransport(boolean force) {
    synchronized (this) {
      WebSocket ws = socket;
      if (force && ws == null && closingSocket != null && closingGeneration == generation.get()) {
        closingSocket.cancel();
        return;
      }
      socket = null;
      if (ws != null) {
        closingSocket = ws;
        closingGeneration = generation.get();
      }
      ListenerDelivery delivery = listenerDelivery;
      ListenerClose closing = ws != null && delivery != null ? new ListenerClose(delivery) : null;
      if (closing != null) {
        // Publish before cancel can complete the receiver (even without starting a worker).
        listenerClose = closing;
      }
      try {
        synchronized (pumpLock) {
          // An accepted receive failure must still reach the worker even if close races it.
          if (delivery != null && terminalFailure == null) {
            delivery.cancel();
          }
          pendingResponses.clear();
          locallyClosed = true;
          terminal = true;
          pumpLock.notifyAll();
        }
        if (ws != null) {
          if (connectionListener.openLatch.getCount() > 0) {
            connectionListener.terminate(
                Errors.connection(
                    SdkErrorCode.SDK_CONNECTION_ERROR, "websocket closed during connect", null),
                ws);
          } else if (force || !ws.close(1000, "bye")) {
            ws.cancel();
          }
        }
      } finally {
        if (closing != null) {
          closing.finished.countDown();
          // Reconnect and concurrent close take this monitor only after transport cleanup.
          listenerClose = null;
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

  private int sendFrame(ObjectNode frame) {
    WebSocket ws = socket;
    synchronized (sendLock) {
      synchronized (this) {
        synchronized (pumpLock) {
          if (terminalFailure != null) {
            throw terminalFailure;
          }
          if (ws == null || terminal || sessionFinished) {
            throw illegalState("session not connected");
          }
          if (socket != ws) {
            throw Errors.connection(
                SdkErrorCode.SDK_CONNECTION_ERROR, "websocket is no longer connected", null);
          }
          if (connectionListener.openLatch.getCount() > 0) {
            throw illegalState("session not connected");
          }
          String type = frame.path("type").asText();
          if (finishRequested) {
            if ("session.finish".equals(type)) {
              return generation.get();
            }
            throw illegalState("session.finish already sent; close and reconnect before new work");
          }
          String payload = frame.toString();
          try {
            if (!ws.send(payload)) {
              throw Errors.fromSdkErrorCode(SdkErrorCode.SDK_WS_UPSTREAM_QUEUE_FULL);
            }
          } catch (RuntimeException failure) {
            failListenerLocked(failure);
            throw failure;
          }
          if ("input_audio_buffer.append".equals(type)
              || "input_image_buffer.append".equals(type)) {
            log.debug("realtime send media: type={}, chars={}", type, payload.length());
          } else {
            log.debug("realtime send text: {}", WsSession.abbreviateFrame(payload));
          }
          if ("response.create".equals(type)) {
            pendingResponses.addLast(frame.path("event_id").asText());
          } else if ("session.finish".equals(type)) {
            finishRequested = true;
          }
          return generation.get();
        }
      }
    }
  }

  // With this and pumpLock held, reserve the active generation's failure and abort its socket.
  // The receiver reports it outside both locks, even if a result callback is still in progress.
  private void failListenerLocked(RuntimeException failure) {
    if (listenerDelivery != null) {
      terminalFailure = failure;
      terminal = true;
      delivered.clear();
      if (socket != null) {
        socket.cancel();
        socket = null;
      }
      pumpLock.notifyAll();
    }
  }

  private Duration connectTimeout() {
    return options.getTimeout() != null ? options.getTimeout() : WsSession.DEFAULT_CONNECT_TIMEOUT;
  }

  private void offerInbound(Inbound inbound) {
    synchronized (this) {
      synchronized (pumpLock) {
        if (inbound.generation != generation.get() || terminal) {
          return;
        }
        if (inbound.failure != null) {
          terminalFailure = inbound.failure;
          terminal = true;
        } else if (inbound.closed) {
          terminal = true;
          boolean missingAck =
              finishRequested && !sessionFinished && dialect != RealtimeDialect.OMNI_V38;
          if (hasUnfinishedResponse()
              || missingAck
              || (!sawCompletion && !(finishRequested && dialect == RealtimeDialect.OMNI_V38))) {
            terminalFailure =
                Errors.connection(
                    SdkErrorCode.SDK_CONNECTION_ERROR,
                    "websocket closed before session.finished/response.done",
                    null);
          }
        } else {
          if (sessionFinished && "session.finished".equals(inbound.event.path("type").asText())) {
            return;
          }
          Integer capacity = options.getWsQueueCapacity();
          if (capacity != null && capacity > 0 && delivered.size() >= capacity) {
            delivered.clear();
            terminal = true;
            terminalFailure = Errors.fromSdkErrorCode(SdkErrorCode.SDK_WS_QUEUE_CAPACITY_EXCEEDED);
          } else {
            try {
              // Record on arrival, before a later outbound request can claim this response.
              record(inbound.event);
              delivered.addLast(inbound.event);
            } catch (RuntimeException e) {
              terminal = true;
              terminalFailure = e;
            }
          }
        }
        if (terminalFailure != null && socket != null) {
          socket.cancel();
          socket = null;
        }
        pumpLock.notifyAll();
      }
    }
  }

  private boolean hasUnfinishedResponse() {
    return responseActive || !pendingResponses.isEmpty();
  }

  private boolean isSessionComplete() {
    return sessionFinished || (dialect == RealtimeDialect.OMNI_V38 && !hasUnfinishedResponse());
  }

  private void awaitInbound(long deadline, String operation) {
    awaitInbound(deadline, operation, true);
  }

  private void awaitInbound(long deadline, String operation, boolean failOnTimeout) {
    long remaining = deadline - System.nanoTime();
    if (remaining <= 0) {
      if (failOnTimeout) {
        throw Errors.timeout(SdkErrorCode.SDK_TIMEOUT, operation, null);
      }
      return;
    }
    try {
      TimeUnit.NANOSECONDS.timedWait(pumpLock, remaining);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw Errors.connection(SdkErrorCode.SDK_CONNECTION_INTERRUPTED, operation, e);
    }
  }

  private void record(JsonNode event) {
    String type = event.path("type").asText();
    switch (type) {
      case "session.created":
        sessionId = event.path("session").path("id").asText(null);
        connectionListener.callbacks.sessionCreated(sessionId);
        break;
      case "response.created":
        responseActive = true;
        pendingResponses.pollFirst();
        lastResponseId = event.path("response").path("id").asText(null);
        responseCreateNanos = System.nanoTime();
        firstAudioDelay = null;
        firstTextDelay = null;
        break;
      case "response.audio.delta":
        if (responseCreateNanos >= 0 && firstAudioDelay == null) {
          firstAudioDelay = Duration.ofNanos(System.nanoTime() - responseCreateNanos);
        }
        break;
      case "response.audio_transcript.delta":
        if (responseCreateNanos >= 0 && firstTextDelay == null) {
          firstTextDelay = Duration.ofNanos(System.nanoTime() - responseCreateNanos);
        }
        break;
      case "response.done":
        String responseId =
            event.path("response").path("id").asText(event.path("response_id").asText(null));
        if (responseId == null || responseId.equals(lastResponseId) || !responseActive) {
          responseActive = false;
          sawCompletion = true;
        }
        break;
      case "session.finished":
        if (sessionFinished) {
          break;
        }
        sessionFinished = true;
        if (dialect == RealtimeDialect.OMNI_V38 && hasUnfinishedResponse()) {
          terminalFailure =
              Errors.connection(
                  SdkErrorCode.SDK_CONNECTION_ERROR,
                  "session.finished received before response.done",
                  null);
          throw terminalFailure;
        }
        sawCompletion = true;
        completionDrainDeadlineNanos = System.nanoTime() + COMPLETION_DRAIN_GRACE_NANOS;
        break;
      case "error":
        JsonNode error = event.path("error");
        if ("invalid_request_error".equals(error.path("type").asText())) {
          pendingResponses.remove(error.path("event_id").asText(null));
        }
        break;
      default:
        break;
    }
  }

  private static SdkException illegalState(String detail) {
    return Errors.fromSdkErrorCode(
        SdkErrorCode.SDK_WS_ILLEGAL_STATE, Collections.singletonMap("detail", detail));
  }

  /** Identifies both the listener generation and its in-progress explicit socket cleanup. */
  private static final class ListenerClose {
    final ListenerDelivery delivery;
    final CountDownLatch finished = new CountDownLatch(1);

    ListenerClose(ListenerDelivery delivery) {
      this.delivery = delivery;
    }
  }

  /** One inbound item: either a text event, a transport failure, or a close notification. */
  private static final class Inbound {
    final int generation;
    final JsonNode event;
    final RuntimeException failure;
    final boolean closed;

    private Inbound(int generation, JsonNode event, RuntimeException failure, boolean closed) {
      this.generation = generation;
      this.event = event;
      this.failure = failure;
      this.closed = closed;
    }

    static Inbound text(int generation, JsonNode event) {
      return new Inbound(generation, event, null, false);
    }

    static Inbound failure(int generation, RuntimeException failure) {
      return new Inbound(generation, null, failure, false);
    }

    static Inbound closed(int generation) {
      return new Inbound(generation, null, null, true);
    }
  }

  private final class Listener extends WebSocketListener {
    /** Frames arriving with a stale generation are dropped (anti-cross-generation). */
    private final int gen;

    private final CountDownLatch openLatch = new CountDownLatch(1);
    private final WsCallbacks callbacks = new WsCallbacks(options, transport.config().getOnClose());
    private final ListenerDelivery delivery = listenerDelivery;
    private final RealtimeListener target = businessListener;
    private boolean deliveryStarted;
    private RuntimeException openFailure;

    Listener(int gen) {
      this.gen = gen;
    }

    synchronized void startDelivery() {
      if (delivery != null && !deliveryStarted) {
        deliveryStarted = true;
        delivery.start(callbacks.getConnectionInfo(), () -> receiveListener(gen, delivery, target));
      }
    }

    private boolean stale() {
      return gen != generation.get();
    }

    @Override
    public void onOpen(WebSocket webSocket, Response response) {
      synchronized (RealtimeSession.this) {
        if (!stale() && socket == webSocket) {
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
      if (stale()) {
        return;
      }
      JsonNode event;
      try {
        event = JsonSupport.readTree(text);
      } catch (RuntimeException e) {
        log.debug("realtime recv text: {}", WsSession.abbreviateFrame(text));
        offerInbound(Inbound.failure(gen, e));
        return;
      }
      String type = event.path("type").asText();
      if ("response.audio.delta".equals(type)) {
        log.debug("realtime recv media: type={}, chars={}", type, text.length());
      } else {
        log.debug("realtime recv text: {}", WsSession.abbreviateFrame(text));
      }
      offerInbound(Inbound.text(gen, event));
    }

    @Override
    public void onClosing(WebSocket webSocket, int code, String reason) {
      log.debug("realtime closing: code={}, reason={}, sessionId={}", code, reason, sessionId);
      callbacks.closing(code, reason);
      webSocket.close(code == 1005 ? 1000 : code, reason);
      recordTransportClose(webSocket);
    }

    @Override
    public void onClosed(WebSocket webSocket, int code, String reason) {
      log.debug("realtime closed: code={}, reason={}, sessionId={}", code, reason, sessionId);
      synchronized (RealtimeSession.this) {
        // Creation, publication and registration hold this same monitor, including early failure.
        transport.unregisterWebSocket(webSocket);
        if (closingSocket == webSocket) {
          closingSocket = null;
        }
      }
      callbacks.closed(code, reason);
      recordTransportClose(webSocket);
    }

    private void recordTransportClose(WebSocket webSocket) {
      // Publish the old generation's terminal outcome before a reconnect can see an empty socket.
      synchronized (RealtimeSession.this) {
        if (!stale()) {
          clearCurrentSocket(webSocket);
          offerInbound(Inbound.closed(gen));
        }
      }
    }

    @Override
    public void onFailure(WebSocket webSocket, Throwable t, Response response) {
      RuntimeException mapped = WsSession.mapFailure(t, response);
      log.warn(
          "realtime failure: {}, httpStatus={}, sessionId={}",
          mapped.getMessage(),
          response == null ? "none" : response.code(),
          sessionId);
      synchronized (RealtimeSession.this) {
        // Creation, publication and registration hold this same monitor, including early failure.
        transport.unregisterWebSocket(webSocket);
        if (closingSocket == webSocket) {
          closingSocket = null;
        }
      }
      callbacks.failed(mapped);
      synchronized (RealtimeSession.this) {
        if (stale()) {
          return;
        }
        terminate(mapped, null);
        clearCurrentSocket(webSocket);
        offerInbound(Inbound.failure(gen, mapped));
      }
    }

    /**
     * Records the first handshake outcome and wakes every waiter, which all surface the same
     * exception. A losing call is a no-op; a successful handshake has already counted the latch
     * down, so {@code null} means the connection is usable.
     */
    RuntimeException terminate(RuntimeException candidate, WebSocket ws) {
      synchronized (RealtimeSession.this) {
        if (openLatch.getCount() == 0) {
          return openFailure;
        }
        if (openFailure == null) {
          openFailure = candidate;
        }
        openLatch.countDown();
        if (ws != null) {
          if (socket == ws) {
            socket = null;
          }
          ws.cancel();
        }
        return openFailure;
      }
    }

    private void clearCurrentSocket(WebSocket webSocket) {
      synchronized (RealtimeSession.this) {
        if (socket == webSocket) {
          socket = null;
        }
      }
    }
  }
}
