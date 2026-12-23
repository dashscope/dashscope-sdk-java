// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.transport.ws;

import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.function.Consumer;

/**
 * One task's view over a WebSocket (audio design §3): implemented by {@link WsSession} (dedicated
 * socket) and by {@link WsConnection.TaskHandle} (a demultiplexed task on a shared socket). Sends
 * are lock-protected; {@link #recv} blocks on its caller's thread. Pull consumers supply that
 * thread; listener-consuming sessions instead own one serial receive worker, using {@link
 * ListenerDelivery} outside session locks. The transport queues inbound events and does not run
 * data-listener callbacks on WebSocket IO threads. RequestOptions lifecycle notifications use the
 * connection's separate serial callback queue.
 */
public interface TaskChannel extends AutoCloseable {
  String taskId();

  /** Wait for the asynchronously initiated physical upgrade; close/cancel wakes this waiter. */
  void awaitOpen(Duration timeout);

  /** End this lease. Pools reuse only after recv consumed task-finished on a healthy socket. */
  void release();

  /** Immediately abort the current socket/lease and wake open and receive waiters. */
  void cancel();

  /**
   * True only after the transport observes a parsed task-finished or task-failed for this task.
   * This is receipt metadata, not the session outcome: the pending event still needs receiving. It
   * does not permit sends on a closed session or detached task.
   */
  boolean isTerminalReceived();

  /**
   * The terminal task-finished/task-failed event observed by the transport, or null if none was
   * received yet. Non-blocking receipt metadata: it neither consumes the queued event nor waits for
   * one, so it is safe to read under session state locks.
   */
  TaskEvent terminalEvent();

  /**
   * Existing physical handshake snapshot, or null before a successful handshake. Shared task
   * handles return the same snapshot/connection ID, including when reused sequentially. Reading
   * this metadata does not initiate a handshake or dispatch lifecycle callbacks.
   */
  WsConnectionInfo connectionInfo();

  void notifyTaskStarted(TaskEvent event, Consumer<WsTaskInfo> callback);

  /** Deliver a session-defined lifecycle notification through the connection's serial queue. */
  <T> void notifyLifecycle(T info, Consumer<T> callback);

  /** Send a text frame (already-serialized JSON). Full upstream queue → SdkException. */
  void sendText(String json);

  /** Send a raw binary frame (no header; ownership rules apply on shared connections). */
  void sendBinary(ByteBuffer data);

  /**
   * Next inbound item for this task, blocking up to {@code timeout}; {@code null} on timeout.
   * FAILURE events throw their carried exception.
   */
  TaskEvent recv(Duration timeout);

  /**
   * Idempotent. A pool lease physically closes only its current socket, never a subsequent lease.
   * On a low-level shared connection this detaches the task only; if the task owns a binary lane
   * and has not reached its terminal event, the whole shared connection is torn down instead
   * (binary frames carry no task id, so the lane cannot be handed over safely). A local close is
   * surfaced to a blocked {@link #recv} as a {@code LOCAL_CLOSED} event; a binary-owner teardown is
   * surfaced to every unfinished task, including the closer, as a terminal event instead (a thrown
   * failure — or {@code CLOSED} if the peer closed the connection concurrently).
   */
  @Override
  void close();
}
