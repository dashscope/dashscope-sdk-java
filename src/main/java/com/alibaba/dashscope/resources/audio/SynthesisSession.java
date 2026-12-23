// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.audio;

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
import com.alibaba.dashscope.types.audio.LastResponse;
import com.alibaba.dashscope.types.audio.TtsSessionParams;
import com.alibaba.dashscope.types.common.Usage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;

/**
 * TTS duplex session (audio design §1.2): ws task protocol, text up, binary audio down. A
 * pre-registered {@link SynthesisListener} receives both text and audio on one serial SDK worker,
 * without filtering away either frame type. Listener and pull mode are mutually exclusive as soon
 * as a pull accessor is called.
 *
 * <p>In pull mode, {@link #events()} (text only) and {@link #audioChunks()} (audio only) share one
 * single-use reader: whichever claims first (at {@code iterator()} time) wins, and any second claim
 * throws {@link SdkException} immediately. Frames are consumed on delivery — a reader that starts
 * late sees only the frames not yet consumed, e.g. buffered before {@link #stop()}. {@link
 * #close()} is idempotent and terminal (same as ASR): create a new session for another task. The
 * SDK leases an exclusive socket at {@code start()} and returns it only after successful
 * consumption.
 */
public final class SynthesisSession implements AutoCloseable {
  private static final String TASK_GROUP = "audio";
  private static final String TASK = "tts";
  private static final String FUNCTION = "SpeechSynthesizer";
  private static final String DIRECTIVE_CANCEL = "cancel";

  private final HttpTransport transport;
  private final String url;
  private final TtsSessionParams params;
  private final RequestOptions options;
  private final Duration receiveTimeout;
  private final int bufferCapacity;

  private final Object pumpLock = new Object();
  private final ReentrantLock receiveLock = new ReentrantLock(true);
  private final Deque<TaskEvent> delivered = new ArrayDeque<>();
  private final AtomicBoolean cancelSent = new AtomicBoolean(false);
  private final AtomicReference<String> activeReader = new AtomicReference<>();
  private final AtomicBoolean readerCreated = new AtomicBoolean(false);
  private final AtomicBoolean closed = new AtomicBoolean(false);
  private long eventSequence;
  private boolean explicitCloseStarted;
  private boolean connectionBegan;
  private boolean pullClaimed;
  private SynthesisListener listener;
  private volatile ListenerDelivery listenerDelivery;
  private volatile CountDownLatch listenerCloseCleanup;

  private volatile TaskChannel channel;
  private volatile String taskId;
  private volatile boolean starting;
  private volatile boolean started;
  private volatile boolean terminal;
  private boolean taskFinishedConsumed;
  private volatile RuntimeException terminalFailure;
  private volatile LastResponse lastResponse;
  private volatile Usage usage;
  private volatile String requestId;
  private volatile long firstTextNanos = -1;
  private volatile long stopNanos = -1;
  private volatile Duration firstPackageDelay;
  private volatile Duration lastPackageDelay;

  SynthesisSession(
      HttpTransport transport, String url, TtsSessionParams params, RequestOptions options) {
    this.transport = transport;
    this.url = url;
    this.params = params;
    this.options = options == null ? RequestOptions.NONE : options;
    this.bufferCapacity =
        this.options.getWsQueueCapacity() != null ? this.options.getWsQueueCapacity() : 0;
    this.receiveTimeout =
        this.options.getTimeout() != null
            ? this.options.getTimeout()
            : transport.config().getTimeout();
  }

  /**
   * Acquire an exclusive SDK lease with binary downlink, send run-task, and wait for task-started.
   */
  public void start() {
    final ListenerDelivery delivery;
    synchronized (pumpLock) {
      if (closed.get()) {
        throw illegalState("SynthesisSession is closed and cannot be restarted");
      }
      if (connectionBegan || channel != null || starting) {
        throw illegalState("session already started");
      }
      connectionBegan = true;
      delivery = listenerDelivery;
      starting = true;
    }

    final TaskChannel newChannel;
    try {
      Map<String, Object> parameters = new LinkedHashMap<>();
      if (params.getVoice() != null) {
        parameters.put("voice", params.getVoice());
      }
      if (params.getFormat() != null) {
        parameters.put("format", params.getFormat());
      }
      if (params.getSampleRate() != null) {
        parameters.put("sample_rate", params.getSampleRate());
      }
      if (params.getVolume() != null) {
        parameters.put("volume", params.getVolume());
      }
      if (params.getSpeechRate() != null) {
        parameters.put("speech_rate", params.getSpeechRate());
      }
      if (params.getPitchRate() != null) {
        parameters.put("pitch_rate", params.getPitchRate());
      }
      if (Boolean.TRUE.equals(params.getEnableSsml())) {
        parameters.put("enable_ssml", true);
      }
      if (params.getInstruction() != null) {
        parameters.put("instruction", params.getInstruction());
      }
      if (params.getSeed() != null) {
        parameters.put("seed", params.getSeed());
      }
      if (params.getStyle() != null) {
        parameters.put("style", params.getStyle());
      }
      if (params.getLanguageHints() != null) {
        parameters.put("language_hints", params.getLanguageHints());
      }
      if (params.getPreTaskId() != null) {
        parameters.put("pre_task_id", params.getPreTaskId());
      }
      if (params.getParameters() != null) {
        parameters.putAll(params.getParameters());
      }
      String newTaskId = TaskProtocol.resolveTaskId(parameters);
      ObjectMapper mapper = JsonSupport.mapper();
      ObjectNode payload = TaskProtocol.newPayload(params.getModel(), TASK_GROUP, TASK, FUNCTION);
      payload.set("input", mapper.createObjectNode());
      payload.set("parameters", mapper.valueToTree(parameters));
      synchronized (pumpLock) {
        if (!starting || closed.get()) {
          throw illegalState("session closed while connecting");
        }
        // Publish ownership atomically with acquisition; close must not miss a starting channel.
        newChannel =
            transport
                .wsConnectionPool()
                .acquire(
                    transport, url, TASK_GROUP, options, newTaskId, bufferCapacity, false, true);
        taskId = newTaskId;
        channel = newChannel;
      }
      newChannel.awaitOpen(receiveTimeout);
      synchronized (pumpLock) {
        if (channel != newChannel || !starting || closed.get()) {
          throw illegalState("session closed while connecting");
        }
        newChannel.sendText(
            TaskProtocol.frame(
                    TaskProtocol.RUN_TASK, newTaskId, TaskProtocol.STREAMING_DUPLEX, payload)
                .toString());
      }
      long deadline = System.nanoTime() + receiveTimeout.toNanos();
      while (true) {
        long observedSequence;
        synchronized (pumpLock) {
          if (terminalFailure != null) {
            throw terminalFailure;
          }
          if (channel != newChannel) {
            throw illegalState("session closed while waiting for task-started");
          }
          if (started) {
            break;
          }
          if (terminal) {
            throw illegalState("task ended before task-started");
          }
          observedSequence = eventSequence;
        }
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0) {
          throw Errors.timeout(
              SdkErrorCode.SDK_TIMEOUT, "waiting for task-started after run-task", null);
        }
        pumpOnce(newChannel, Duration.ofNanos(remaining), observedSequence);
      }
    } catch (RuntimeException e) {
      synchronized (pumpLock) {
        if (!closed.get()) {
          failReceive(e);
        }
      }
      // A published channel is cleaned up by failReceive or by the explicit close that took it.
      notifyListenerFailure();
      throw e;
    } finally {
      synchronized (pumpLock) {
        starting = false;
      }
    }
    if (delivery != null) {
      final TaskChannel ch = newChannel;
      delivery.start(ch.connectionInfo(), () -> receiveListener(ch, delivery));
    }
  }

  /** continue-task carrying {@code payload.input.text} (2.x SpeechSynthesizerV2 parity). */
  public void sendText(String text) {
    try {
      sendTextInternal(text);
    } finally {
      notifyListenerFailure();
    }
  }

  private void sendTextInternal(String text) {
    if (text == null || text.isEmpty()) {
      throw new IllegalArgumentException("text must not be empty");
    }
    synchronized (pumpLock) {
      if (terminalFailure != null) {
        throw terminalFailure;
      }
      if (!started || terminal || channel == null || listenerTerminalReceived(channel)) {
        throw sendBlockedFailure("sendText outside an active task");
      }
      if (firstTextNanos < 0) {
        firstTextNanos = System.nanoTime();
      }
      ObjectNode input = JsonSupport.mapper().createObjectNode();
      input.put("text", text);
      sendContinue(input);
    }
  }

  /** continue-task {@code {input:{flush:true}}} — synthesize buffered text without ending. */
  public void flush() {
    flush(null);
  }

  /**
   * Flush carrying extra {@code payload.input} fields (2.x {@code streamingFlush(JsonObject)}
   * parity). The flush flag is set last so {@code extra} cannot disable it.
   */
  public void flush(Map<String, Object> extra) {
    try {
      flushInternal(extra);
    } finally {
      notifyListenerFailure();
    }
  }

  private void flushInternal(Map<String, Object> extra) {
    synchronized (pumpLock) {
      if (terminalFailure != null) {
        throw terminalFailure;
      }
      if (!started || terminal || channel == null || listenerTerminalReceived(channel)) {
        throw sendBlockedFailure("flush outside an active task");
      }
      ObjectNode input = JsonSupport.mapper().createObjectNode();
      if (extra != null) {
        extra.forEach((key, value) -> input.set(key, JsonSupport.mapper().valueToTree(value)));
      }
      input.put("flush", true);
      sendContinue(input);
    }
  }

  /** finish-task and wait for task-finished with the client receive timeout. */
  public void stop() {
    stop(receiveTimeout);
  }

  /** finish-task and wait for task-finished, bounded by {@code timeout}. */
  public void stop(Duration timeout) {
    finishAndWait(null, timeout);
  }

  /**
   * finish-task with {@code directive:cancel} — once only, and never sent after a terminal event.
   */
  public void cancel() {
    cancel(receiveTimeout);
  }

  public void cancel(Duration timeout) {
    finishAndWait(DIRECTIVE_CANCEL, timeout);
  }

  private void finishAndWait(String directive, Duration timeout) {
    try {
      finishAndWaitInternal(directive, timeout);
    } finally {
      notifyListenerFailure();
    }
  }

  private void finishAndWaitInternal(String directive, Duration timeout) {
    long deadline = System.nanoTime() + timeout.toNanos();
    final TaskChannel ch;
    synchronized (pumpLock) {
      if (terminalFailure != null) {
        throw terminalFailure;
      }
      ch = channel;
      if (ch == null || !started || terminal) {
        return;
      }
      // If the listener task already has a terminal queued, skip the send but still pump below.
      if (!listenerTerminalReceived(ch)) {
        if (DIRECTIVE_CANCEL.equals(directive) && !cancelSent.compareAndSet(false, true)) {
          return;
        }
        try {
          ch.sendText(
              TaskProtocol.finishTaskFrame(taskId, TaskProtocol.STREAMING_DUPLEX, directive)
                  .toString());
        } catch (RuntimeException e) {
          // Transport may have closed or detached before our pump receives the genuine terminal.
          if (!ch.isTerminalReceived()) {
            throw failReceive(e);
          }
        }
        if (stopNanos < 0) {
          stopNanos = System.nanoTime();
        }
      }
    }
    while (true) {
      long remaining;
      long observedSequence;
      synchronized (pumpLock) {
        if (terminalFailure != null) {
          throw terminalFailure;
        }
        if (terminal || channel != ch) {
          return;
        }
        observedSequence = eventSequence;
        remaining = deadline - System.nanoTime();
        if (remaining <= 0) {
          throw failReceive(
              Errors.timeout(
                  SdkErrorCode.SDK_TIMEOUT, "waiting for task-finished after finish-task", null));
        }
      }
      pumpOnce(
          ch, Duration.ofNanos(Math.min(remaining, receiveTimeout.toNanos())), observedSequence);
    }
  }

  /**
   * Text events only: JsonNode for text frames (task-finished included). Audio is never part of
   * this stream — read it from {@link #audioChunks()}. Single-use and mutually exclusive with
   * {@link #audioChunks()} (a second claim throws); frames are consumed on delivery; task-failed
   * raises.
   */
  public Iterable<JsonNode> events() {
    claimPull();
    return () -> {
      claimReader("events");
      return readerIterator("events", false);
    };
  }

  /** Audio frames only. Single-use, mutually exclusive with {@link #events()}. */
  public Iterable<byte[]> audioChunks() {
    claimPull();
    return () -> {
      claimReader("audioChunks");
      return readerIterator("audioChunks", true);
    };
  }

  /** Register before the first start; listener delivery and pull views are mutually exclusive. */
  public void setListener(SynthesisListener listener) {
    java.util.Objects.requireNonNull(listener, "listener");
    synchronized (pumpLock) {
      if (connectionBegan || closed.get()) {
        throw illegalState("listener must be registered before the first start");
      }
      if (pullClaimed) {
        throw illegalState("listener and pull readers are mutually exclusive");
      }
      this.listener = listener;
      listenerDelivery =
          new ListenerDelivery(
              "dashscope-tts-listener",
              listener::onConnected,
              () -> {
                final TaskChannel ch;
                synchronized (pumpLock) {
                  ch = channel;
                }
                listener.onComplete();
                releaseCompleted(ch);
              },
              listener::onError,
              this::close);
    }
  }

  /** Wait for listener delivery and channel cleanup; never call from the listener worker. */
  public boolean awaitCompletion(Duration timeout) {
    ListenerDelivery delivery = listenerDelivery;
    if (delivery == null) {
      throw illegalState("no listener registered");
    }
    long began = System.nanoTime();
    if (!delivery.awaitCompletion(timeout)) {
      return false;
    }
    CountDownLatch cleanup = listenerCloseCleanup;
    if (cleanup == null) {
      return true;
    }
    long remaining = timeout.toNanos() - (System.nanoTime() - began);
    try {
      return cleanup.await(Math.max(0L, remaining), TimeUnit.NANOSECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return false;
    }
  }

  private void claimPull() {
    synchronized (pumpLock) {
      if (listener != null) {
        throw illegalState("listener and pull readers are mutually exclusive");
      }
      pullClaimed = true;
    }
  }

  private void notifyListenerFailure() {
    ListenerDelivery delivery;
    RuntimeException failure;
    synchronized (pumpLock) {
      delivery = listenerDelivery;
      failure = terminalFailure;
    }
    if (delivery != null && failure != null) {
      delivery.fail(failure);
    }
  }

  private void receiveListener(TaskChannel ch, ListenerDelivery delivery) {
    while (true) {
      TaskEvent event = null;
      long observedSequence;
      boolean canceled;
      synchronized (pumpLock) {
        if (terminalFailure != null) {
          throw terminalFailure;
        }
        canceled = closed.get();
        if (!canceled && !delivered.isEmpty()) {
          event = delivered.removeFirst();
        } else if (!canceled && terminal) {
          return;
        }
        observedSequence = eventSequence;
      }
      if (canceled) {
        delivery.cancel();
        return;
      }
      if (event == null) {
        pumpOnce(ch, receiveTimeout, observedSequence);
      } else if (event.getKind() == TaskEvent.Kind.BINARY) {
        byte[] audio = toBytes(event.getBinary());
        delivery.dispatch(() -> listener.onAudio(audio));
      } else if (event.getKind() == TaskEvent.Kind.TEXT) {
        JsonNode raw = event.getRaw();
        delivery.dispatch(() -> listener.onEvent(raw));
      }
    }
  }

  private void releaseCompleted(TaskChannel ch) {
    synchronized (pumpLock) {
      if (ch == null
          || channel != ch
          || !taskFinishedConsumed
          || terminalFailure != null
          || closed.get()) {
        return;
      }
      channel = null;
      started = false;
    }
    ch.release();
  }

  public String getTaskId() {
    return taskId;
  }

  public String getRequestId() {
    return requestId;
  }

  /** The last text frame's header and latest non-empty task usage, retained after failure. */
  public LastResponse getLastResponse() {
    return lastResponse;
  }

  public Usage getUsage() {
    return usage;
  }

  /** First text sent to first audio/result; null until both happened. */
  public Duration getFirstPackageDelay() {
    return firstPackageDelay;
  }

  /** finish-task to task-finished; null until both happened. */
  public Duration getLastPackageDelay() {
    return lastPackageDelay;
  }

  /**
   * Idempotent and terminal. Physically close the currently owned socket; a lease already returned
   * after successful consumption is unaffected. NOT restartable.
   */
  @Override
  public void close() {
    close(false);
  }

  /** Immediately abort the lease; unlike cancel(), this does not send a finish-task directive. */
  public void forceClose() {
    close(true);
  }

  private void close(boolean abort) {
    final TaskChannel ch;
    final ListenerDelivery delivery;
    final RuntimeException failure;
    final CountDownLatch cleanup;
    synchronized (pumpLock) {
      if (explicitCloseStarted) {
        return;
      }
      explicitCloseStarted = true;
      ch = closeState();
      delivery = listenerDelivery;
      failure = terminalFailure;
      // Publish before cancel can complete delivery without a worker.
      cleanup = ch != null && delivery != null ? new CountDownLatch(1) : null;
      listenerCloseCleanup = cleanup;
    }
    try {
      if (delivery != null) {
        if (failure != null) {
          delivery.fail(failure);
        } else {
          delivery.cancel();
        }
      }
      if (ch != null) {
        if (abort) {
          ch.cancel();
        } else {
          ch.close();
        }
      }
    } finally {
      if (cleanup != null) {
        cleanup.countDown();
      }
    }
  }

  // Caller holds pumpLock. Reserve failures without canceling their listener notification.
  private TaskChannel closeState() {
    closed.set(true);
    starting = false;
    started = false;
    terminal = true;
    delivered.clear();
    activeReader.set(null);
    TaskChannel ch = channel;
    channel = null;
    return ch;
  }

  private void claimReader(String kind) {
    if (!readerCreated.compareAndSet(false, true)) {
      throw illegalState("the synthesis stream is single-use");
    }
    while (true) {
      String current = activeReader.get();
      if (current == null) {
        if (activeReader.compareAndSet(null, kind)) {
          return;
        }
      } else if (!current.equals(kind)) {
        throw illegalState("events() and audioChunks() are mutually exclusive; active: " + current);
      } else {
        throw illegalState(kind + " already has an active reader");
      }
    }
  }

  private void releaseReader(String kind) {
    activeReader.compareAndSet(kind, null);
  }

  @SuppressWarnings("unchecked")
  private <T> Iterator<T> readerIterator(String kind, boolean audioOnly) {
    return new Iterator<T>() {
      private Object next;

      @Override
      public boolean hasNext() {
        while (true) {
          TaskChannel ch;
          long observedSequence;
          boolean exhausted;
          synchronized (pumpLock) {
            if (terminalFailure != null) {
              next = null;
              releaseReader(kind);
              throw terminalFailure;
            }
            if (closed.get()) {
              next = null;
              releaseReader(kind);
              return false;
            }
            if (next != null) {
              return true;
            }
            if (!delivered.isEmpty()) {
              TaskEvent event = delivered.removeFirst();
              if (event.getKind() == TaskEvent.Kind.BINARY) {
                if (audioOnly) {
                  next = toBytes(event.getBinary());
                }
              } else if (event.getKind() == TaskEvent.Kind.TEXT && !audioOnly) {
                next = event.getRaw();
              }
              continue;
            }
            exhausted = terminal;
            ch = channel;
            if (!exhausted && ch == null) {
              throw failReceive(illegalState("session not started or already closed"));
            }
            observedSequence = eventSequence;
          }
          if (exhausted) {
            releaseCompleted(ch);
            releaseReader(kind);
            return false;
          }
          pumpOnce(ch, receiveTimeout, observedSequence);
        }
      }

      @Override
      public T next() {
        if (!hasNext()) {
          throw new NoSuchElementException();
        }
        synchronized (pumpLock) {
          if (terminalFailure != null) {
            next = null;
            throw terminalFailure;
          }
          if (closed.get()) {
            next = null;
            throw new NoSuchElementException();
          }
          Object out = next;
          next = null;
          return (T) out;
        }
      }
    };
  }

  private void sendContinue(ObjectNode input) {
    ObjectNode payload = JsonSupport.mapper().createObjectNode();
    payload.set("input", input);
    TaskChannel ch = channel;
    try {
      ch.sendText(
          TaskProtocol.frame(
                  TaskProtocol.CONTINUE_TASK, taskId, TaskProtocol.STREAMING_DUPLEX, payload)
              .toString());
    } catch (RuntimeException e) {
      RuntimeException business = pendingBusinessFailure(ch);
      if (business != null) {
        throw business;
      }
      // A task terminal may arrive after the pre-send check; leave it queued for the listener.
      throw listenerTerminalReceived(ch) ? e : failReceive(e);
    }
  }

  /** A blocked send still owes the caller a received task-failed's mapped business error. */
  private RuntimeException sendBlockedFailure(String detail) {
    TaskChannel ch = channel;
    if (ch != null && started && !terminal) {
      RuntimeException business = pendingBusinessFailure(ch);
      if (business != null) {
        return business;
      }
    }
    return illegalState(detail);
  }

  private RuntimeException pendingBusinessFailure(TaskChannel ch) {
    TaskEvent event = ch.terminalEvent();
    if (event != null && TaskProtocol.TASK_FAILED.equals(event.getEvent())) {
      recordText(event);
      // Do not lock terminalFailure here: queued results must still drain to the listener,
      // which reaches the same mapped error when it consumes the queued task-failed.
      return failTask(event);
    }
    return null;
  }

  private boolean listenerTerminalReceived(TaskChannel ch) {
    return listenerDelivery != null && ch.isTerminalReceived();
  }

  private void pumpOnce(TaskChannel ch, Duration timeout, long observedSequence) {
    try {
      pumpOnceInternal(ch, timeout, observedSequence);
    } finally {
      // Never run listener cleanup while holding receiveLock or pumpLock.
      notifyListenerFailure();
    }
  }

  private void pumpOnceInternal(TaskChannel ch, Duration timeout, long observedSequence) {
    long deadline = System.nanoTime() + timeout.toNanos();
    synchronized (pumpLock) {
      if (channel != ch || terminal || eventSequence != observedSequence) {
        return;
      }
    }
    boolean acquired = false;
    try {
      // Lock order is receiveLock -> pumpLock; never wait for recv under the state lock.
      long remaining = deadline - System.nanoTime();
      if (remaining <= 0 || !receiveLock.tryLock(remaining, TimeUnit.NANOSECONDS)) {
        return;
      }
      acquired = true;
      synchronized (pumpLock) {
        if (channel != ch || terminal || eventSequence != observedSequence) {
          return;
        }
      }
      remaining = deadline - System.nanoTime();
      if (remaining <= 0) {
        return;
      }
      TaskEvent event = ch.recv(Duration.ofNanos(remaining));
      synchronized (pumpLock) {
        if (channel != ch || terminal || event == null) {
          return;
        }
        eventSequence++;
        switch (event.getKind()) {
          case TEXT:
            recordText(event);
            if (TaskProtocol.TASK_FAILED.equals(event.getEvent())) {
              throw failTask(event);
            }
            if (starting && TaskProtocol.TASK_STARTED.equals(event.getEvent())) {
              if (!started) {
                started = true;
                ch.notifyTaskStarted(event, options.getOnTaskStarted());
              }
              break;
            }
            bufferEvent(event);
            markFirstPackageIfDue(event);
            if (TaskProtocol.TASK_FINISHED.equals(event.getEvent())) {
              taskFinishedConsumed = true;
              markTerminal(event);
              ch.notifyLifecycle(lastResponse, options.getOnTaskFinished());
            }
            break;
          case BINARY:
            bufferEvent(event);
            markFirstPackageIfDue(event);
            break;
          case CLOSED:
            throw Errors.connection(
                SdkErrorCode.SDK_CONNECTION_ERROR, "websocket closed before task-finished", null);
          case LOCAL_CLOSED:
            terminal = true;
            break;
          case FAILURE:
            throw event.getFailure();
          default:
            break;
        }
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      RuntimeException failure =
          Errors.connection(SdkErrorCode.SDK_CONNECTION_INTERRUPTED, "waiting for task event", e);
      synchronized (pumpLock) {
        if (channel == ch) {
          throw failReceive(failure);
        }
        if (terminalFailure != null) {
          throw terminalFailure;
        }
      }
      throw failure;
    } catch (RuntimeException e) {
      synchronized (pumpLock) {
        if (channel == ch) {
          throw failReceive(e);
        }
        if (terminalFailure != null) {
          throw terminalFailure;
        }
      }
      throw e;
    } finally {
      if (acquired) {
        receiveLock.unlock();
      }
    }
  }

  private void bufferEvent(TaskEvent event) {
    if (bufferCapacity > 0 && delivered.size() >= bufferCapacity) {
      throw Errors.fromSdkErrorCode(SdkErrorCode.SDK_WS_QUEUE_CAPACITY_EXCEEDED);
    }
    delivered.add(event);
  }

  private RuntimeException failReceive(RuntimeException failure) {
    if (terminalFailure == null) {
      terminalFailure = failure;
    }
    TaskChannel ch = closeState();
    if (ch != null) {
      closeAfterFailure(ch, terminalFailure);
    }
    return terminalFailure;
  }

  private static void closeAfterFailure(TaskChannel ch, RuntimeException failure) {
    try {
      ch.close();
    } catch (RuntimeException closeFailure) {
      if (closeFailure != failure) {
        failure.addSuppressed(closeFailure);
      }
    }
  }

  private void markFirstPackageIfDue(TaskEvent event) {
    if (firstPackageDelay == null && firstTextNanos >= 0) {
      firstPackageDelay = Duration.ofNanos(event.getReceivedNanos() - firstTextNanos);
    }
  }

  private void markTerminal(TaskEvent event) {
    terminal = true;
    if (stopNanos >= 0) {
      lastPackageDelay = Duration.ofNanos(event.getReceivedNanos() - stopNanos);
    }
  }

  private void recordText(TaskEvent event) {
    JsonNode payload = event.getPayload();
    JsonNode usageNode = payload == null ? null : payload.get("usage");
    if (usageNode != null && usageNode.isObject() && usageNode.size() > 0) {
      usage = JsonSupport.mapper().convertValue(usageNode, Usage.class);
    }
    lastResponse =
        LastResponse.of(
            event.getEvent(),
            event.getTaskId(),
            event.getRequestId(),
            event.getErrorCode(),
            event.getErrorMessage(),
            usage);
    if (event.getRequestId() != null) {
      requestId = event.getRequestId();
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

  private static byte[] toBytes(java.nio.ByteBuffer buffer) {
    java.nio.ByteBuffer slice = buffer.slice();
    byte[] out = new byte[slice.remaining()];
    slice.get(out);
    return out;
  }

  private static SdkException illegalState(String detail) {
    return Errors.fromSdkErrorCode(
        SdkErrorCode.SDK_WS_ILLEGAL_STATE, Collections.singletonMap("detail", detail));
  }
}
