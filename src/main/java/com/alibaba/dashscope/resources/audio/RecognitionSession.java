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
import com.alibaba.dashscope.types.audio.AsrResult;
import com.alibaba.dashscope.types.audio.AsrSessionParams;
import com.alibaba.dashscope.types.audio.LastResponse;
import com.alibaba.dashscope.types.common.Usage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * ASR realtime session (audio design §1.1): ws duplex over the task protocol. Pull consumers use
 * one send thread + one receive thread, {@code finally close()}. A pre-registered {@link
 * RecognitionListener} instead receives callbacks on one serial SDK worker.
 *
 * <p>In pull mode, pumped events are buffered for {@link #events()}/{@link #results()} replay,
 * including when {@code stop()} is called before consuming results. Listener mode removes events on
 * delivery and completes only after the protocol terminal and buffered data are drained. A new
 * listener task cannot start until the previous worker and its final callback finish. The SDK
 * leases one exclusive socket at {@link #start()} and reuses it only after successful consumption.
 * {@link #close()} is idempotent and terminal, physically closing the current lease.
 */
public final class RecognitionSession implements AutoCloseable {
  private static final String TASK_GROUP = "audio";
  private static final String TASK = "asr";
  private static final String FUNCTION = "recognition";

  private final HttpTransport transport;
  private final String url;
  private final AsrSessionParams params;
  private final RequestOptions options;
  private final Duration receiveTimeout;
  private final int bufferCapacity;

  private final Object pumpLock = new Object();
  private final ReentrantLock receiveLock = new ReentrantLock(true);
  // Pull retains indexed replay history; listener mode replaces it with a consuming FIFO.
  private List<TaskEvent> delivered = new ArrayList<>();
  private Deque<TaskEvent> listenerPending;
  private long generation;
  private long eventSequence;
  private boolean closed;
  private boolean explicitCloseStarted;
  private boolean connectionBegan;
  private boolean pullClaimed;
  private RecognitionListener listener;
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
  private volatile long firstFrameNanos = -1;
  private volatile long stopNanos = -1;
  private volatile Duration firstPackageDelay;
  private volatile Duration lastPackageDelay;

  RecognitionSession(
      HttpTransport transport, String url, AsrSessionParams params, RequestOptions options) {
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

  /** Acquire an exclusive SDK lease, send run-task, and block until task-started. */
  public void start() {
    ListenerDelivery previous;
    boolean reused;
    synchronized (pumpLock) {
      previous = listenerDelivery;
      reused = connectionBegan;
    }
    // Do not let a previous worker (including its terminal callback) touch a new generation.
    try {
      if (previous != null && reused && !previous.awaitCompletion(Duration.ZERO)) {
        throw illegalState("previous listener delivery has not completed");
      }
    } catch (IllegalStateException selfAwait) {
      // start() retains the session's SDK illegal-state contract even inside a callback.
      throw illegalState("previous listener delivery has not completed");
    }
    final long currentGeneration;
    final ListenerDelivery delivery;
    synchronized (pumpLock) {
      if (closed) {
        throw illegalState("RecognitionSession is closed and cannot be restarted");
      }
      if (channel != null || starting) {
        throw illegalState("session already started; stop() or close() first");
      }
      if (listenerDelivery != previous) {
        throw illegalState("listener registration changed while starting");
      }
      if (listener != null && connectionBegan) {
        listenerDelivery = newListenerDelivery(listener);
      }
      delivery = listenerDelivery;
      connectionBegan = true;
      currentGeneration = ++generation;
      starting = true;
      started = false;
      stagedEvents().clear();
      terminal = false;
      taskFinishedConsumed = false;
      terminalFailure = null;
      lastResponse = null;
      usage = null;
      requestId = null;
      firstFrameNanos = -1;
      stopNanos = -1;
      firstPackageDelay = null;
      lastPackageDelay = null;
    }

    final TaskChannel newChannel;
    try {
      Map<String, Object> parameters = new LinkedHashMap<>();
      if (params.getFormat() != null) {
        parameters.put("format", params.getFormat());
      }
      if (params.getSampleRate() != null) {
        parameters.put("sample_rate", params.getSampleRate());
      }
      if (params.getVocabularyId() != null) {
        parameters.put("vocabulary_id", params.getVocabularyId());
      }
      if (params.getDisfluencyRemovalEnabled() != null) {
        parameters.put("disfluency_removal_enabled", params.getDisfluencyRemovalEnabled());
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
      if (params.getPhraseId() != null) {
        // phraseId rides as top-level resources (design §1.4), never inside parameters.
        payload
            .putArray("resources")
            .addObject()
            .put("resource_id", params.getPhraseId())
            .put("resource_type", "asr_phrase");
      }
      synchronized (pumpLock) {
        if (generation != currentGeneration || !starting || closed) {
          throw illegalState("session closed while connecting");
        }
        // Publish ownership atomically with acquisition; close must not miss a starting channel.
        newChannel =
            transport
                .wsConnectionPool()
                .acquire(
                    transport, url, TASK_GROUP, options, newTaskId, bufferCapacity, true, false);
        taskId = newTaskId;
        channel = newChannel;
      }
      newChannel.awaitOpen(receiveTimeout);
      synchronized (pumpLock) {
        if (generation != currentGeneration || channel != newChannel || !starting || closed) {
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
          if (generation != currentGeneration) {
            throw illegalState("session closed while waiting for task-started");
          }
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
        if (generation == currentGeneration && !closed) {
          failReceive(e);
        }
      }
      // A published channel is cleaned up by failReceive or by the explicit close that took it.
      notifyListenerFailure();
      throw e;
    } finally {
      synchronized (pumpLock) {
        if (generation == currentGeneration) {
          starting = false;
        }
      }
    }
    if (delivery != null) {
      final TaskChannel ch = newChannel;
      delivery.start(ch.connectionInfo(), () -> receiveListener(ch, currentGeneration, delivery));
    }
  }

  /** Send one binary audio frame (zero-copy path upstream; at most one copy internally). */
  public void sendAudioFrame(byte[] data) {
    sendAudioFrame(ByteBuffer.wrap(data));
  }

  public void sendAudioFrame(ByteBuffer data) {
    try {
      sendAudioFrameInternal(data);
    } finally {
      notifyListenerFailure();
    }
  }

  private void sendAudioFrameInternal(ByteBuffer data) {
    synchronized (pumpLock) {
      if (terminalFailure != null) {
        throw terminalFailure;
      }
      if (!started || terminal || channel == null || listenerTerminalReceived(channel)) {
        throw sendBlockedFailure("sendAudioFrame outside an active task");
      }
      if (firstFrameNanos < 0) {
        firstFrameNanos = System.nanoTime();
      }
      TaskChannel ch = channel;
      try {
        ch.sendBinary(data);
      } catch (RuntimeException e) {
        throw handleSendFailure(ch, e);
      }
    }
  }

  /** continue-task with the map carried as {@code payload.input} verbatim (2.x parity). */
  public void updateContext(Map<String, Object> payloadInput) {
    try {
      updateContextInternal(payloadInput);
    } finally {
      notifyListenerFailure();
    }
  }

  private void updateContextInternal(Map<String, Object> payloadInput) {
    if (payloadInput == null) {
      throw new IllegalArgumentException("payloadInput must not be null");
    }
    ObjectMapper mapper = JsonSupport.mapper();
    ObjectNode payload = TaskProtocol.newPayload(params.getModel(), TASK_GROUP, TASK, FUNCTION);
    payload.set("input", mapper.valueToTree(payloadInput));
    synchronized (pumpLock) {
      if (terminalFailure != null) {
        throw terminalFailure;
      }
      if (!started || terminal || channel == null || listenerTerminalReceived(channel)) {
        throw sendBlockedFailure("updateContext outside an active task");
      }
      TaskChannel ch = channel;
      try {
        ch.sendText(
            TaskProtocol.frame(
                    TaskProtocol.CONTINUE_TASK, taskId, TaskProtocol.STREAMING_DUPLEX, payload)
                .toString());
      } catch (RuntimeException e) {
        throw handleSendFailure(ch, e);
      }
    }
  }

  private boolean listenerTerminalReceived(TaskChannel ch) {
    return listenerDelivery != null && ch.isTerminalReceived();
  }

  private RuntimeException handleSendFailure(TaskChannel ch, RuntimeException failure) {
    RuntimeException business = pendingBusinessFailure(ch);
    if (business != null) {
      return business;
    }
    // A task terminal may arrive after the pre-send check; leave it queued for the listener.
    return listenerTerminalReceived(ch) ? failure : failReceive(failure);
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

  /** finish-task and wait for task-finished with the client receive timeout. */
  public void stop() {
    stop(receiveTimeout);
  }

  /**
   * finish-task and wait for task-finished, bounded by {@code timeout} (fixes the 2.x unbounded
   * {@code stopLatch.await()} deadlock). Events pumped while waiting stay buffered for {@link
   * #events()}/{@link #results()}.
   */
  public void stop(Duration timeout) {
    try {
      stopInternal(timeout);
    } finally {
      notifyListenerFailure();
    }
  }

  private void stopInternal(Duration timeout) {
    long deadline = System.nanoTime() + timeout.toNanos();
    final TaskChannel ch;
    final long currentGeneration;
    synchronized (pumpLock) {
      if (terminalFailure != null) {
        throw terminalFailure;
      }
      ch = channel;
      currentGeneration = generation;
      if (ch == null || !started || terminal) {
        return;
      }
      // If the listener task already has a terminal queued, skip the send but still pump below.
      if (!listenerTerminalReceived(ch)) {
        try {
          ch.sendText(
              TaskProtocol.finishTaskFrame(taskId, TaskProtocol.STREAMING_DUPLEX, null).toString());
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
        if (generation != currentGeneration) {
          return;
        }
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

  /** Raw event frames (header included), task-finished included; task-failed raises. */
  public Iterable<JsonNode> events() {
    claimPull();
    return () ->
        new Iterator<JsonNode>() {
          private final Iterator<TaskEvent> it = eventIterator();

          @Override
          public boolean hasNext() {
            return it.hasNext();
          }

          @Override
          public JsonNode next() {
            TaskEvent event = it.next();
            return event.getKind() == TaskEvent.Kind.TEXT ? event.getRaw() : null;
          }
        };
  }

  /** Typed results: result-generated only, server heartbeat sentences filtered out. */
  public Iterable<AsrResult> results() {
    claimPull();
    return () ->
        new Iterator<AsrResult>() {
          private final long iteratorGeneration = currentGeneration();
          private final Iterator<TaskEvent> it = eventIterator(iteratorGeneration);
          private AsrResult next;

          @Override
          public boolean hasNext() {
            while (true) {
              synchronized (pumpLock) {
                if (iteratorGeneration != generation || closed) {
                  next = null;
                  if (iteratorGeneration == generation && terminalFailure != null) {
                    throw terminalFailure;
                  }
                  return false;
                }
                if (next != null) {
                  return true;
                }
              }
              if (!it.hasNext()) {
                return false;
              }
              TaskEvent event = it.next();
              final AsrResult result;
              synchronized (pumpLock) {
                if (iteratorGeneration != generation) {
                  return false;
                }
                if (terminalFailure != null) {
                  throw terminalFailure;
                }
                if (closed) {
                  return false;
                }
                try {
                  result = toResult(event);
                } catch (RuntimeException failure) {
                  throw failReceive(failure);
                }
              }
              if (result == null) {
                continue;
              }
              synchronized (pumpLock) {
                next = result;
              }
            }
          }

          @Override
          public AsrResult next() {
            if (!hasNext()) {
              throw new NoSuchElementException();
            }
            synchronized (pumpLock) {
              if (iteratorGeneration != generation || closed) {
                next = null;
                if (iteratorGeneration == generation && terminalFailure != null) {
                  throw terminalFailure;
                }
                throw new NoSuchElementException();
              }
              AsrResult out = next;
              next = null;
              return out;
            }
          }
        };
  }

  /** Register before the first start; listener delivery and pull views are mutually exclusive. */
  public void setListener(RecognitionListener listener) {
    java.util.Objects.requireNonNull(listener, "listener");
    synchronized (pumpLock) {
      if (connectionBegan || closed) {
        throw illegalState("listener must be registered before the first start");
      }
      if (pullClaimed) {
        throw illegalState("listener and pull readers are mutually exclusive");
      }
      this.listener = listener;
      delivered = null;
      listenerPending = new ArrayDeque<>();
      listenerDelivery = newListenerDelivery(listener);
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
    if (cleanup == null || listenerDelivery != delivery) {
      // A natural completion may have been followed by a newer generation's explicit close.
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

  private ListenerDelivery newListenerDelivery(RecognitionListener target) {
    return new ListenerDelivery(
        "dashscope-asr-listener",
        target::onConnected,
        () -> {
          final TaskChannel ch;
          final long completedGeneration;
          synchronized (pumpLock) {
            ch = channel;
            completedGeneration = generation;
          }
          target.onComplete();
          releaseCompleted(ch, completedGeneration);
        },
        target::onError,
        this::close);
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

  private void receiveListener(TaskChannel ch, long workerGeneration, ListenerDelivery delivery) {
    while (true) {
      TaskEvent event = null;
      long observedSequence;
      boolean canceled;
      synchronized (pumpLock) {
        if (generation != workerGeneration) {
          throw illegalState("listener generation changed before completion");
        }
        if (terminalFailure != null) {
          throw terminalFailure;
        }
        canceled = closed;
        if (!canceled && !listenerPending.isEmpty()) {
          event = listenerPending.removeFirst();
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
      } else {
        AsrResult result = toResult(event);
        if (result != null) {
          delivery.dispatch(() -> listener.onResult(result));
        }
      }
    }
  }

  private void releaseCompleted(TaskChannel ch, long completedGeneration) {
    synchronized (pumpLock) {
      if (ch == null
          || generation != completedGeneration
          || channel != ch
          || !taskFinishedConsumed
          || terminalFailure != null
          || closed) {
        return;
      }
      channel = null;
      started = false;
    }
    ch.release();
  }

  private static AsrResult toResult(TaskEvent event) {
    if (event.getKind() != TaskEvent.Kind.TEXT
        || !TaskProtocol.RESULT_GENERATED.equals(event.getEvent())
        || event.getPayload() == null) {
      return null;
    }
    JsonNode output = event.getPayload().get("output");
    JsonNode sentence = output == null ? null : output.get("sentence");
    if (sentence == null || !sentence.isObject()) {
      return null;
    }
    ObjectNode typedOutput = ((ObjectNode) output).deepCopy();
    JsonNode usageNode = event.getPayload().get("usage");
    if (usageNode != null && usageNode.isObject() && !typedOutput.has("usage")) {
      typedOutput.set("usage", usageNode);
    }
    AsrResult result = JsonSupport.mapper().convertValue(typedOutput, AsrResult.class);
    return result.getSentence() != null && Boolean.TRUE.equals(result.getSentence().getHeartbeat())
        ? null
        : result;
  }

  public String getTaskId() {
    return taskId;
  }

  public String getRequestId() {
    return requestId;
  }

  /** The last text frame's header and latest non-empty task usage. */
  public LastResponse getLastResponse() {
    return lastResponse;
  }

  public Usage getUsage() {
    return usage;
  }

  /** First audio frame to first result; null until both happened. */
  public Duration getFirstPackageDelay() {
    return firstPackageDelay;
  }

  /** finish-task to task-finished; null until both happened. */
  public Duration getLastPackageDelay() {
    return lastPackageDelay;
  }

  /**
   * Idempotent and terminal. Physically close the currently owned socket; a lease already returned
   * after successful consumption is unaffected. Create a new session to run another task.
   */
  @Override
  public void close() {
    close(false);
  }

  /** Immediately abort the current lease and wake open/receive waiters; terminal and idempotent. */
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

  // Caller holds pumpLock. Failure cleanup must not cancel a yet-to-be-notified listener error.
  private TaskChannel closeState() {
    starting = false;
    started = false;
    closed = true;
    terminal = true;
    stagedEvents().clear();
    TaskChannel ch = channel;
    channel = null;
    return ch;
  }

  private long currentGeneration() {
    synchronized (pumpLock) {
      return generation;
    }
  }

  private Iterator<TaskEvent> eventIterator() {
    return eventIterator(currentGeneration());
  }

  private Iterator<TaskEvent> eventIterator(long iteratorGeneration) {
    return new Iterator<TaskEvent>() {
      private int index;

      @Override
      public boolean hasNext() {
        while (true) {
          TaskChannel ch;
          long observedSequence;
          boolean exhausted;
          synchronized (pumpLock) {
            if (iteratorGeneration != generation) {
              return false;
            }
            if (terminalFailure != null) {
              throw terminalFailure;
            }
            if (closed) {
              return false;
            }
            if (index < delivered.size()) {
              return true;
            }
            exhausted = terminal;
            ch = channel;
            if (!exhausted && ch == null) {
              throw failReceive(illegalState("session not started or already closed"));
            }
            observedSequence = eventSequence;
          }
          if (exhausted) {
            releaseCompleted(ch, iteratorGeneration);
            return false;
          }
          pumpOnce(ch, receiveTimeout, observedSequence);
        }
      }

      @Override
      public TaskEvent next() {
        if (!hasNext()) {
          throw new NoSuchElementException();
        }
        synchronized (pumpLock) {
          if (iteratorGeneration != generation) {
            throw new NoSuchElementException();
          }
          if (terminalFailure != null) {
            throw terminalFailure;
          }
          if (closed || index >= delivered.size()) {
            throw new NoSuchElementException();
          }
          return delivered.get(index++);
        }
      }
    };
  }

  /** Pump one inbound event into the session buffer; terminal events flip state. */
  private void pumpOnce(TaskChannel ch, Duration timeout, long observedSequence) {
    try {
      pumpOnceInternal(ch, timeout, observedSequence);
    } finally {
      // Internal pumping has released both receiveLock and pumpLock before listener cleanup.
      notifyListenerFailure();
    }
  }

  private void pumpOnceInternal(TaskChannel ch, Duration timeout, long observedSequence) {
    long deadline = System.nanoTime() + timeout.toNanos();
    final long receiveGeneration;
    synchronized (pumpLock) {
      if (channel != ch || terminal || eventSequence != observedSequence) {
        return;
      }
      receiveGeneration = generation;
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
            if (TaskProtocol.RESULT_GENERATED.equals(event.getEvent())
                && firstPackageDelay == null
                && firstFrameNanos >= 0) {
              firstPackageDelay = Duration.ofNanos(event.getReceivedNanos() - firstFrameNanos);
            }
            if (TaskProtocol.TASK_FINISHED.equals(event.getEvent())) {
              terminal = true;
              taskFinishedConsumed = true;
              if (stopNanos >= 0) {
                lastPackageDelay = Duration.ofNanos(event.getReceivedNanos() - stopNanos);
              }
              ch.notifyLifecycle(lastResponse, options.getOnTaskFinished());
            }
            break;
          case BINARY:
            bufferEvent(event);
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
        if (generation == receiveGeneration && terminalFailure != null) {
          throw terminalFailure;
        }
      }
      throw failure;
    } catch (RuntimeException e) {
      synchronized (pumpLock) {
        if (channel == ch) {
          throw failReceive(e);
        }
        if (generation == receiveGeneration && terminalFailure != null) {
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

  private Collection<TaskEvent> stagedEvents() {
    return listenerPending != null ? listenerPending : delivered;
  }

  private void bufferEvent(TaskEvent event) {
    Collection<TaskEvent> staging = stagedEvents();
    if (bufferCapacity > 0 && staging.size() >= bufferCapacity) {
      throw Errors.fromSdkErrorCode(SdkErrorCode.SDK_WS_QUEUE_CAPACITY_EXCEEDED);
    }
    staging.add(event);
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

  private static SdkException illegalState(String detail) {
    return Errors.fromSdkErrorCode(
        SdkErrorCode.SDK_WS_ILLEGAL_STATE, Collections.singletonMap("detail", detail));
  }
}
