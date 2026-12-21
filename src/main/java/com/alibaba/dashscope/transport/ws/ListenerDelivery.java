// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.transport.ws;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Internal SDK utility, public only for consuming resources in other packages. One single-use
 * receiver owns connected, data and terminal listener delivery; there is no callback queue.
 *
 * <p>Consuming sessions must exclude pull consumers, call this utility outside session locks, and
 * pass the existing successful handshake's metadata to {@link #start}. The receive loop interprets
 * protocol events and releases its resources in a finally block, including on normal completion.
 * Explicit close must call {@link #cancel} and close the session/channel to wake a blocked receive;
 * this utility neither invents protocol events nor interrupts the receiver. Handshake/start errors
 * must call {@link #fail} outside locks before being rethrown to the caller. RequestOptions
 * lifecycle callbacks remain independent and are not dispatched by this utility.
 */
public final class ListenerDelivery {
  private final Object lock = new Object();
  private final CountDownLatch finished = new CountDownLatch(1);
  private final String threadName;
  private final Consumer<WsConnectionInfo> connected;
  private final Runnable complete;
  private final Consumer<Throwable> error;
  private final Runnable closeOnFailure;
  private Thread worker;
  private Throwable failure;
  private boolean canceled;
  private boolean cleanupPending;
  private boolean terminalSelected;

  /**
   * Callbacks must be non-null (use no-ops for optional notifications). closeOnFailure is an
   * internal cleanup hook, not a listener: it runs on the failing thread, must close/wake the
   * receive channel, and must not await delivery. It may safely call cancel or fail again.
   */
  public ListenerDelivery(
      String threadName,
      Consumer<WsConnectionInfo> connected,
      Runnable complete,
      Consumer<Throwable> error,
      Runnable closeOnFailure) {
    this.threadName = Objects.requireNonNull(threadName, "threadName");
    this.connected = Objects.requireNonNull(connected, "connected");
    this.complete = Objects.requireNonNull(complete, "complete");
    this.error = Objects.requireNonNull(error, "error");
    this.closeOnFailure = Objects.requireNonNull(closeOnFailure, "closeOnFailure");
  }

  /**
   * Starts connected then the receive loop on one daemon worker. Normal return selects complete,
   * unless failed or canceled. A prior failure/cancellation makes start a no-op; otherwise starting
   * twice is illegal. The metadata is the physical connection's existing snapshot, not a new ID.
   */
  public void start(WsConnectionInfo info, Runnable receiveLoop) {
    Objects.requireNonNull(info, "info");
    Objects.requireNonNull(receiveLoop, "receiveLoop");
    synchronized (lock) {
      if (canceled || failure != null || terminalSelected) {
        return;
      }
      if (worker != null) {
        throw new IllegalStateException("Listener receiver already started");
      }
      launch(() -> runWorker(info, receiveLoop));
    }
  }

  private void launch(Runnable action) {
    worker = new Thread(action, threadName);
    worker.setDaemon(true);
    worker.start();
  }

  private void runWorker(WsConnectionInfo info, Runnable receiveLoop) {
    try {
      if (info != null) {
        dispatch(() -> connected.accept(info));
        if (active()) {
          receiveLoop.run();
        }
      }
    } catch (Throwable cause) {
      fail(cause);
    } finally {
      deliverTerminal();
    }
  }

  private boolean active() {
    synchronized (lock) {
      return !canceled && failure == null && !terminalSelected;
    }
  }

  /**
   * Runs a data callback synchronously on the receive worker, outside the utility lock, retaining
   * no callback/data after return. Other threads are rejected. After failure/cancel it is a no-op.
   * Callback exceptions record failure and are rethrown to stop the consuming receive loop.
   */
  public void dispatch(Runnable callback) {
    Objects.requireNonNull(callback, "callback");
    synchronized (lock) {
      if (Thread.currentThread() != worker) {
        throw new IllegalStateException("Listener dispatch requires the receive worker");
      }
      if (canceled || failure != null || terminalSelected) {
        return;
      }
    }
    try {
      callback.run();
    } catch (Throwable cause) {
      fail(cause);
      if (cause instanceof RuntimeException) {
        throw (RuntimeException) cause;
      }
      if (cause instanceof Error) {
        throw (Error) cause;
      }
      throw new IllegalStateException("Listener callback failed", cause);
    }
  }

  /**
   * First failure wins unless cancellation/terminal delivery already won. Cleanup runs outside the
   * lock before error delivery and completion. Before start, an error-only worker is launched;
   * after start, the existing worker delivers error only after its active callback/loop has exited.
   */
  public void fail(Throwable cause) {
    Objects.requireNonNull(cause, "cause");
    synchronized (lock) {
      if (canceled || failure != null || terminalSelected) {
        return;
      }
      // Reserve the error BEFORE cleanup: session.close() may reenter cancel().
      failure = cause;
      cleanupPending = true;
      if (worker == null) {
        launch(() -> runWorker(null, null));
      }
    }
    try {
      closeAfterFailure();
    } finally {
      synchronized (lock) {
        cleanupPending = false;
        lock.notifyAll();
      }
    }
  }

  private void closeAfterFailure() {
    try {
      closeOnFailure.run();
    } catch (Throwable ignored) {
      // Cleanup must not replace the original failure or log potentially sensitive exceptions.
    }
  }

  /**
   * Suppresses success/error if cancellation wins first; the session must also close its channel.
   */
  public void cancel() {
    synchronized (lock) {
      if (failure != null || terminalSelected) {
        return;
      }
      canceled = true;
      if (worker == null) {
        terminalSelected = true;
        finished.countDown();
      }
    }
  }

  private void deliverTerminal() {
    Throwable cause;
    boolean notifyComplete;
    boolean interrupted = false;
    synchronized (lock) {
      while (cleanupPending) {
        try {
          lock.wait();
        } catch (InterruptedException ignored) {
          // Even an externally interrupted receiver must wait for failure cleanup to finish.
          interrupted = true;
        }
      }
      terminalSelected = true;
      cause = failure;
      notifyComplete = cause == null && !canceled;
    }
    if (interrupted) {
      Thread.currentThread().interrupt();
    }
    try {
      if (cause != null) {
        error.accept(cause);
      } else if (notifyComplete) {
        complete.run();
      }
    } catch (Throwable ignored) {
      // A terminal callback cannot recursively notify error; never log its sensitive Throwable.
      if (cause == null) {
        closeAfterFailure();
      }
    } finally {
      synchronized (lock) {
        failure = null;
      }
      finished.countDown();
    }
  }

  /**
   * Waits for dispatch, terminal callback and cleanup to actually finish (not just terminal
   * selection). Returns false on timeout/interruption, preserving interrupt status. Self-await is
   * illegal even with a zero timeout. A negative timeout is illegal.
   */
  public boolean awaitCompletion(Duration timeout) {
    Objects.requireNonNull(timeout, "timeout");
    if (timeout.isNegative()) {
      throw new IllegalArgumentException("timeout must not be negative");
    }
    synchronized (lock) {
      if (Thread.currentThread() == worker) {
        throw new IllegalStateException("Listener receiver cannot await itself");
      }
    }
    try {
      return finished.await(timeout.toNanos(), TimeUnit.NANOSECONDS);
    } catch (InterruptedException ignored) {
      Thread.currentThread().interrupt();
      return false;
    }
  }
}
