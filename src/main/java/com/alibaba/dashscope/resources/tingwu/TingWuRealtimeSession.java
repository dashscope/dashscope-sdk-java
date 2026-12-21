// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.tingwu;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.errors.Errors;
import com.alibaba.dashscope.errors.SdkErrorCode;
import com.alibaba.dashscope.errors.SdkException;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.ws.ListenerDelivery;
import com.alibaba.dashscope.transport.ws.TaskChannel;
import com.alibaba.dashscope.transport.ws.TaskEvent;
import com.alibaba.dashscope.transport.ws.TaskProtocol;
import com.alibaba.dashscope.types.tingwu.TingWuRealtimeParams;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Realtime TingWu session (ws duplex, task protocol; task_group {@code aigc}, task {@code
 * multimodal-generation}, function {@code generation}). Nothing connects until {@link #start()}.
 *
 * <p>Use one pull reader via {@link #events()}, or register a listener before the first start for
 * serial delivery on an SDK worker. Both modes stream raw frames through {@code speech-end} or
 * {@code task-finished}, inclusive. Always {@link #close()} the session when no longer needed.
 */
public final class TingWuRealtimeSession implements AutoCloseable {
  private static final String TASK_GROUP = "aigc";
  private static final String TASK = "multimodal-generation";
  private static final String FUNCTION = "generation";
  private static final String ACTION_TASK_FAILED = "task-failed";
  private static final String ACTION_SPEECH_END = "speech-end";

  private final HttpTransport transport;
  private final String url;
  private final TingWuRealtimeParams params;
  private final RequestOptions options;
  private final Duration receiveTimeout;

  private TaskChannel channel;
  private boolean starting;
  private long generation;
  // Unlike the connection attempt counter, this binding survives local close until restart.
  private long taskGeneration;
  private volatile RuntimeException pullFailure;
  private volatile String taskId;
  private volatile boolean started;
  private boolean terminal;
  private boolean taskFinishedConsumed;
  private volatile String requestId;
  private boolean connectionBegan;
  private boolean pullSelected;
  private volatile Listening listening;

  TingWuRealtimeSession(
      HttpTransport transport, String url, TingWuRealtimeParams params, RequestOptions options) {
    this.transport = transport;
    this.url = url;
    this.params = params;
    this.options = options == null ? RequestOptions.NONE : options;
    this.receiveTimeout =
        this.options.getTimeout() != null
            ? this.options.getTimeout()
            : transport.config().getTimeout();
  }

  /** Register before the first start. Listener delivery and {@link #events()} are exclusive. */
  public void setListener(TingWuRealtimeListener listener) {
    Objects.requireNonNull(listener, "listener");
    synchronized (this) {
      if (connectionBegan) {
        throw illegalState("listener must be registered before the first start");
      }
      if (pullSelected) {
        throw illegalState("listener and pull readers are mutually exclusive");
      }
      listening = new Listening(listener);
    }
  }

  /** Wait for the current listener delivery and any in-progress close; rejects self-await. */
  public boolean awaitCompletion(Duration timeout) {
    Listening current = listening;
    if (current == null) {
      throw illegalState("no listener registered");
    }
    return current.awaitCompletion(timeout);
  }

  /** Acquire an exclusive SDK lease, send run-task, and block until task-started. */
  public void start() {
    final Listening previous;
    synchronized (this) {
      previous = deliveryToReplace();
    }
    if (previous != null) {
      final boolean completed;
      try {
        completed = previous.awaitCompletion(Duration.ZERO);
      } catch (IllegalStateException selfAwait) {
        throw illegalState("previous listener delivery has not completed");
      }
      if (!completed) {
        throw illegalState("previous listener delivery has not completed");
      }
    }

    final Listening current;
    final long attempt;
    synchronized (this) {
      if (channel != null || starting) {
        throw illegalState("session already started; close() before re-starting");
      }
      if (deliveryToReplace() != previous) {
        throw illegalState("session changed while starting");
      }
      if (previous != null) {
        listening = new Listening(previous.listener);
      }
      current = listening;
      connectionBegan = true;
      attempt = ++generation;
      taskGeneration = attempt;
      pullFailure = null;
      starting = true;
      started = false;
      terminal = false;
      taskFinishedConsumed = false;
      requestId = null;
    }
    final TaskChannel ch;
    try {
      ch = startTask(attempt);
    } catch (RuntimeException failure) {
      if (current != null) {
        current.delivery.fail(failure);
      } else {
        synchronized (this) {
          if (generation == attempt) {
            closeChannel();
          }
        }
      }
      throw failure;
    } finally {
      synchronized (this) {
        if (generation == attempt) {
          starting = false;
        }
      }
    }
    if (current != null) {
      current.delivery.start(ch.connectionInfo(), () -> receiveListener(ch, current));
    }
  }

  // Caller holds the session monitor. Pre-start cancellation does not freeze registration.
  private Listening deliveryToReplace() {
    Listening current = listening;
    return current != null && (connectionBegan || current.closeCleanup != null) ? current : null;
  }

  private TaskChannel startTask(long attempt) {
    Map<String, Object> parameters = new LinkedHashMap<>();
    parameters.put("format", params.getFormat());
    parameters.put("sampleRate", params.getSampleRate());
    if (params.getParameters() != null) {
      parameters.putAll(params.getParameters());
    }
    // Named fields win over the parameters escape hatch (Python v2 parity).
    if (params.getTerminology() != null) {
      parameters.put("terminology", params.getTerminology());
    }
    if (params.getMaxEndSilence() != null) {
      parameters.put("maxEndSilence", params.getMaxEndSilence());
    }
    String newTaskId = TaskProtocol.resolveTaskId(parameters);

    ObjectMapper mapper = JsonSupport.mapper();
    ObjectNode payload = TaskProtocol.newPayload(params.getModel(), TASK_GROUP, TASK, FUNCTION);
    ObjectNode input = mapper.createObjectNode();
    input.put("appId", params.getAppId());
    input.put("directive", "start");
    if (params.getWorkspaceId() != null) {
      input.put("workspace_id", params.getWorkspaceId());
    }
    if (params.getDataId() != null) {
      input.put("dataId", params.getDataId());
    }
    payload.set("input", input);
    payload.set("parameters", mapper.valueToTree(parameters));

    final TaskChannel ch;
    synchronized (this) {
      if (generation != attempt || !starting) {
        throw illegalState("session closed while connecting");
      }
      ch =
          transport
              .wsConnectionPool()
              .acquire(
                  transport,
                  url,
                  TingWuService.MODULE,
                  options,
                  newTaskId,
                  options.getWsQueueCapacity() != null ? options.getWsQueueCapacity() : 0,
                  true,
                  false);
      taskId = newTaskId;
      channel = ch;
    }
    ch.awaitOpen(receiveTimeout);
    synchronized (this) {
      if (generation != attempt || channel != ch || !starting) {
        throw illegalState("session closed while connecting");
      }
      ch.sendText(
          TaskProtocol.frame(
                  TaskProtocol.RUN_TASK, newTaskId, TaskProtocol.STREAMING_DUPLEX, payload)
              .toString());
    }
    long deadline = System.nanoTime() + receiveTimeout.toNanos();
    while (true) {
      long remaining = deadline - System.nanoTime();
      if (remaining <= 0) {
        throw Errors.timeout(
            SdkErrorCode.SDK_TIMEOUT, "waiting for task-started after run-task", null);
      }
      TaskEvent event = ch.recv(Duration.ofNanos(remaining));
      synchronized (this) {
        if (generation != attempt || channel != ch || !starting) {
          throw illegalState("session closed while waiting for task-started");
        }
        if (event == null) {
          continue;
        }
        if (event.getKind() == TaskEvent.Kind.TEXT) {
          recordRequestId(event);
          if (TaskProtocol.TASK_STARTED.equals(event.getEvent())) {
            started = true;
            return ch;
          } else if (TaskProtocol.TASK_FAILED.equals(event.getEvent())) {
            throw failTask(event);
          }
        } else if (event.getKind() == TaskEvent.Kind.FAILURE) {
          throw event.getFailure();
        } else if (event.getKind() == TaskEvent.Kind.CLOSED) {
          throw Errors.connection(
              SdkErrorCode.SDK_CONNECTION_ERROR, "websocket closed before task-started", null);
        } else if (event.getKind() == TaskEvent.Kind.LOCAL_CLOSED) {
          throw illegalState("session closed while waiting for task-started");
        }
      }
    }
  }

  /** Send one raw audio frame (format/sampleRate as configured). */
  public void sendAudioFrame(byte[] data) {
    sendAudioFrame(ByteBuffer.wrap(data));
  }

  public void sendAudioFrame(ByteBuffer data) {
    final Listening current;
    final RuntimeException failure;
    synchronized (this) {
      checkPullFailure();
      if (!started || terminal || channel == null || hasPendingTerminal(channel)) {
        throw illegalState("sendAudioFrame outside an active task");
      }
      Objects.requireNonNull(data, "data");
      try {
        channel.sendBinary(data);
        return;
      } catch (RuntimeException e) {
        // Still reject the send, but let delivery consume the terminal that detached this task.
        if (hasPendingTerminal(channel)) {
          throw e;
        }
        current = listening;
        failure = recordSendFailure(e);
      }
    }
    if (current != null) {
      current.delivery.fail(failure);
    }
    throw failure;
  }

  /** Signal end of audio (finish-task with {@code {appId, directive: "stop"}}); does not wait. */
  public void stop() {
    // Do not queue behind the handshake when there is no acknowledged task to stop.
    if (!started && pullFailure == null) {
      return;
    }
    final Listening current;
    final RuntimeException failure;
    synchronized (this) {
      checkPullFailure();
      TaskChannel ch = channel;
      if (ch == null || !started || terminal || hasPendingTerminal(ch)) {
        return;
      }
      ObjectMapper mapper = JsonSupport.mapper();
      ObjectNode input = mapper.createObjectNode();
      input.put("appId", params.getAppId());
      input.put("directive", "stop");
      ObjectNode payload = mapper.createObjectNode();
      payload.set("input", input);
      String frame =
          TaskProtocol.frame(
                  TaskProtocol.FINISH_TASK, ch.taskId(), TaskProtocol.STREAMING_DUPLEX, payload)
              .toString();
      try {
        ch.sendText(frame);
        return;
      } catch (RuntimeException e) {
        // Preserve a received terminal frame if the transport detaches before this send.
        if (hasPendingTerminal(ch)) {
          return;
        }
        current = listening;
        failure = recordSendFailure(e);
      }
    }
    if (current != null) {
      current.delivery.fail(failure);
    }
    throw failure;
  }

  private boolean hasPendingTerminal(TaskChannel ch) {
    return ch.isTerminalReceived();
  }

  // Reserve the cause while holding the state lock, so a racing receive cannot complete instead.
  private RuntimeException recordSendFailure(RuntimeException failure) {
    if (listening == null) {
      if (pullFailure == null) {
        pullFailure = failure;
      }
      terminal = true;
      closeChannel();
      return pullFailure;
    }
    if (listening.sendFailure == null) {
      listening.sendFailure = failure;
    }
    return listening.sendFailure;
  }

  /**
   * Raw event frames (header included), ending at the {@code speech-end} action (inclusive) or
   * task-finished; header- and payload-level task-failed both raise.
   */
  public Iterable<JsonNode> events() {
    synchronized (this) {
      if (listening != null) {
        throw illegalState("listener and pull readers are mutually exclusive");
      }
      pullSelected = true;
    }
    return () -> {
      synchronized (TingWuRealtimeSession.this) {
        return new PullIterator(channel, taskGeneration);
      }
    };
  }

  private final class PullIterator implements Iterator<JsonNode> {
    private final TaskChannel source;
    private final long sourceGeneration;
    private JsonNode next;
    private boolean drained;

    PullIterator(TaskChannel source, long sourceGeneration) {
      this.source = source;
      this.sourceGeneration = sourceGeneration;
    }

    @Override
    public boolean hasNext() {
      synchronized (TingWuRealtimeSession.this) {
        if (sourceGeneration != taskGeneration) {
          next = null;
          drained = true;
          return false;
        }
        checkPullFailure();
        if (drained) {
          return false;
        }
        TaskChannel active = pullChannel(source, sourceGeneration);
        if (next != null && source == channel) {
          return true;
        }
        if (active == null) {
          next = null;
          drained = true;
          completeChannel(source);
          return false;
        }
      }
      JsonNode frame = nextPullEvent(source, sourceGeneration);
      synchronized (TingWuRealtimeSession.this) {
        if (sourceGeneration == taskGeneration) {
          checkPullFailure();
        }
        // A receive already in progress ends quietly on local close or restart.
        next = sourceGeneration == taskGeneration && source == channel ? frame : null;
        if (next == null) {
          drained = true;
          completeChannel(source);
        }
        return next != null;
      }
    }

    @Override
    public JsonNode next() {
      if (!hasNext()) {
        throw new NoSuchElementException();
      }
      synchronized (TingWuRealtimeSession.this) {
        // Revalidate the cached value after hasNext, including close/restart races.
        pullChannel(source, sourceGeneration);
        if (sourceGeneration != taskGeneration || source != channel) {
          next = null;
          drained = true;
          throw new NoSuchElementException();
        }
        JsonNode out = next;
        next = null;
        return out;
      }
    }
  }

  public String getTaskId() {
    return taskId;
  }

  public String getRequestId() {
    return requestId;
  }

  /**
   * Idempotent. Physically close the currently owned socket; a lease already returned after
   * successful task-finished consumption is unaffected. The session may be re-started afterwards.
   */
  @Override
  public void close() {
    close(false);
  }

  /** Immediately abort the current lease and wake open/receive waiters; may restart afterwards. */
  public void forceClose() {
    close(true);
  }

  private void close(boolean abort) {
    final Listening current;
    final CountDownLatch cleanup;
    synchronized (this) {
      current = listening;
      if (current == null) {
        closeChannel(abort);
        return;
      }
      if (current.closeCleanup != null) {
        return;
      }
      // Publish cleanup before cancel can release delivery's latch without a worker.
      cleanup = new CountDownLatch(1);
      current.closeCleanup = cleanup;
    }
    try {
      // Select cancellation before closing the channel and waking the receiver.
      current.delivery.cancel();
    } finally {
      synchronized (this) {
        try {
          if (listening == current) {
            closeChannel(abort);
          }
        } finally {
          cleanup.countDown();
        }
      }
    }
  }

  private void closeChannel() {
    closeChannel(false);
  }

  private void closeChannel(boolean abort) {
    TaskChannel ch = channel;
    channel = null;
    generation++;
    starting = false;
    started = false;
    if (ch != null) {
      if (abort) {
        ch.cancel();
      } else {
        ch.close();
      }
    }
  }

  private void completeChannel(TaskChannel ch) {
    final boolean reusable;
    synchronized (this) {
      if (ch == null || channel != ch || !terminal) {
        return;
      }
      reusable = taskFinishedConsumed;
      channel = null;
      started = false;
    }
    if (reusable) {
      ch.release();
    } else {
      // speech-end alone is not a consumed protocol success, even with a later terminal queued.
      ch.close();
    }
  }

  private void receiveListener(TaskChannel ch, Listening current) {
    while (true) {
      JsonNode frame = nextEvent(ch, current);
      if (frame == null) {
        break;
      }
      current.delivery.dispatch(() -> current.listener.onEvent(frame));
    }
  }

  private void checkPullFailure() {
    if (pullFailure != null) {
      throw pullFailure;
    }
  }

  private synchronized TaskChannel pullChannel(TaskChannel source, long sourceGeneration) {
    if (sourceGeneration != taskGeneration) {
      return null;
    }
    checkPullFailure();
    if (terminal) {
      return null;
    }
    if (channel == null || !started) {
      throw illegalState("events() outside an active task");
    }
    return source == channel ? channel : null;
  }

  private JsonNode nextPullEvent(TaskChannel ch, long sourceGeneration) {
    try {
      return nextEvent(ch, null);
    } catch (RuntimeException failure) {
      synchronized (this) {
        if (sourceGeneration != taskGeneration) {
          return null;
        }
        checkPullFailure();
        if (channel != ch) {
          return null;
        }
        throw recordSendFailure(failure);
      }
    }
  }

  private JsonNode nextEvent(TaskChannel ch, Listening current) {
    while (true) {
      synchronized (this) {
        if (!canReceive(ch, current)) {
          return null;
        }
      }
      TaskEvent event = ch.recv(receiveTimeout);
      synchronized (this) {
        if (!canReceive(ch, current)) {
          return null;
        }
        if (event == null) {
          continue;
        }
        switch (event.getKind()) {
          case TEXT:
            return readText(event);
          case CLOSED:
            throw Errors.connection(
                SdkErrorCode.SDK_CONNECTION_ERROR, "websocket closed before speech-end", null);
          case FAILURE:
            throw event.getFailure();
          case LOCAL_CLOSED:
            // Session-driven close has already canceled the listener and cleared the channel.
            return null;
          default:
            // TingWu downlink is text-only; skip unexpected binaries.
            break;
        }
      }
    }
  }

  private boolean canReceive(TaskChannel ch, Listening current) {
    if (ch == null || channel != ch) {
      return false;
    }
    if (current != null && current.sendFailure != null) {
      throw current.sendFailure;
    }
    return !terminal;
  }

  private JsonNode readText(TaskEvent event) {
    recordRequestId(event);
    if (TaskProtocol.TASK_FAILED.equals(event.getEvent())) {
      throw failTask(event);
    }
    JsonNode output = event.getPayload() == null ? null : event.getPayload().get("output");
    String action =
        output != null && output.hasNonNull("action") ? output.get("action").asText() : null;
    if (ACTION_TASK_FAILED.equals(action)) {
      String message = textOrNull(output.get("errorMessage"));
      throw Errors.fromBusinessCode(
          textOrNull(output.get("errorCode")),
          message != null ? message : "task failed",
          requestId,
          JsonSupport.toPlainValue(event.getRaw()),
          null);
    }
    if (TaskProtocol.TASK_FINISHED.equals(event.getEvent())) {
      terminal = true;
      taskFinishedConsumed = true;
    } else if (ACTION_SPEECH_END.equals(action)) {
      terminal = true;
    }
    return event.getRaw();
  }

  private final class Listening {
    final TingWuRealtimeListener listener;
    final ListenerDelivery delivery;
    // Installed once per generation by its first explicit close, read without the session lock.
    volatile CountDownLatch closeCleanup;
    RuntimeException sendFailure;

    Listening(TingWuRealtimeListener listener) {
      this.listener = listener;
      this.delivery =
          new ListenerDelivery(
              "dashscope-tingwu-listener",
              listener::onConnected,
              () -> {
                final TaskChannel ch;
                synchronized (TingWuRealtimeSession.this) {
                  ch = listening == this ? channel : null;
                }
                listener.onComplete();
                completeChannel(ch);
              },
              listener::onError,
              this::closeAfterFailure);
    }

    private boolean awaitCompletion(Duration timeout) {
      long began = System.nanoTime();
      // Check delivery first so self-await is rejected even while a close is in progress.
      if (!delivery.awaitCompletion(timeout)) {
        return false;
      }
      CountDownLatch cleanup = closeCleanup;
      if (cleanup == null) {
        return true;
      }
      long remaining = timeout.toNanos() - (System.nanoTime() - began);
      try {
        return cleanup.await(Math.max(0L, remaining), TimeUnit.NANOSECONDS);
      } catch (InterruptedException ignored) {
        Thread.currentThread().interrupt();
        return false;
      }
    }

    private void closeAfterFailure() {
      synchronized (TingWuRealtimeSession.this) {
        if (listening == this) {
          terminal = true;
          closeChannel();
        }
      }
    }
  }

  private void recordRequestId(TaskEvent event) {
    JsonNode raw = event.getRaw();
    if (raw == null) {
      return;
    }
    // TingWu frames carry request_id in the header; task-protocol convention is top-level.
    JsonNode header = raw.get("header");
    JsonNode id = header != null ? header.get("request_id") : null;
    if (id == null || !id.isTextual()) {
      id = raw.get("request_id");
    }
    if (id != null && id.isTextual() && !id.asText().isEmpty()) {
      requestId = id.asText();
    }
  }

  private RuntimeException failTask(TaskEvent event) {
    return Errors.fromBusinessCode(
        event.getErrorCode(),
        event.getErrorMessage(),
        requestId,
        JsonSupport.toPlainValue(event.getPayload()),
        null);
  }

  private static String textOrNull(JsonNode node) {
    return node != null && node.isTextual() ? node.asText() : null;
  }

  private static SdkException illegalState(String detail) {
    return Errors.fromSdkErrorCode(
        SdkErrorCode.SDK_WS_ILLEGAL_STATE, Collections.singletonMap("detail", detail));
  }
}
