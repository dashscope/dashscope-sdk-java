// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.LongFunction;
import java.util.function.Supplier;

/**
 * Bridges synchronous service methods onto an {@link Executor} for the async resource tree.
 *
 * <p>Unlike a bare {@code CompletableFuture.supplyAsync(supplier, executor)}, executor saturation
 * (the bounded default pool rejecting the task) fails the returned future instead of throwing
 * {@link RejectedExecutionException} synchronously on the caller thread, keeping the async API's
 * "errors arrive through the future" contract.
 */
public final class AsyncFutures {
  private AsyncFutures() {}

  /**
   * Runs {@code supplier} on {@code executor}, mirroring {@code
   * CompletableFuture.supplyAsync(supplier, executor)} except that executor rejection fails the
   * returned future instead of throwing synchronously.
   */
  public static <T> CompletableFuture<T> supplyAsync(Supplier<T> supplier, Executor executor) {
    CompletableFuture<T> future = new CompletableFuture<>();
    try {
      executor.execute(
          () -> {
            if (future.isDone()) {
              return;
            }
            try {
              future.complete(supplier.get());
            } catch (Throwable t) {
              future.completeExceptionally(t);
            }
          });
    } catch (RejectedExecutionException e) {
      future.completeExceptionally(e);
    }
    return future;
  }

  /** SDK-owned scheduler shared by the root async client and its derived clients. */
  public static final class WaitScheduler extends ScheduledThreadPoolExecutor {
    private final WaitScope waits = new WaitScope();
    // A custom poll executor can run inline on the poll scheduler. Keep deadlines off that thread.
    private final ScheduledThreadPoolExecutor deadlines =
        new ScheduledThreadPoolExecutor(1, r -> daemon(r, "dashscope-wait-deadline-1"));

    public WaitScheduler() {
      super(1, r -> daemon(r, "dashscope-batch-wait-1"));
      setRemoveOnCancelPolicy(true);
      deadlines.setRemoveOnCancelPolicy(true);
    }

    public void closeWaits() {
      waits.close();
      deadlines.shutdownNow();
    }

    private static Thread daemon(Runnable task, String name) {
      Thread thread = new Thread(task, name);
      thread.setDaemon(true);
      return thread;
    }
  }

  /** Tracks only active waits; closing a resource does not close its siblings. */
  public static final class WaitScope {
    private final Map<CompletableFuture<?>, String> pending = new HashMap<>();
    private boolean closed;

    public <T> Wait<T> start(
        ScheduledExecutorService scheduler,
        String resource,
        long start,
        long budgetNanos,
        LongFunction<? extends Throwable> timeout) {
      Wait<T> wait = new Wait<>(scheduler);
      if (!track(wait.future, resource)) {
        return wait;
      }
      ScheduledExecutorService deadlineScheduler = scheduler;
      if (scheduler instanceof WaitScheduler) {
        WaitScheduler shared = (WaitScheduler) scheduler;
        if (!shared.waits.track(wait.future, resource)) {
          return wait;
        }
        deadlineScheduler = shared.deadlines;
      }
      long elapsed = System.nanoTime() - start;
      if (budgetNanos <= elapsed) {
        wait.future.completeExceptionally(timeout.apply(elapsed));
      } else if (deadlineScheduler != null) {
        wait.schedule(
            deadlineScheduler,
            () -> wait.future.completeExceptionally(timeout.apply(System.nanoTime() - start)),
            budgetNanos - elapsed,
            TimeUnit.NANOSECONDS,
            true);
      }
      return wait;
    }

    private boolean track(CompletableFuture<?> future, String resource) {
      synchronized (this) {
        if (!closed) {
          pending.put(future, resource);
          future.whenComplete((value, error) -> remove(future));
          return true;
        }
      }
      future.completeExceptionally(closedWhileWaiting(resource));
      return false;
    }

    private synchronized void remove(CompletableFuture<?> future) {
      pending.remove(future);
    }

    public void close() {
      Map<CompletableFuture<?>, String> active;
      synchronized (this) {
        closed = true;
        active = new HashMap<>(pending);
        pending.clear();
      }
      active.forEach(
          (future, resource) -> future.completeExceptionally(closedWhileWaiting(resource)));
    }

    private static IllegalStateException closedWhileWaiting(String resource) {
      return new IllegalStateException("client closed while waiting for " + resource);
    }
  }

  /** A polling result and the timers canceled when that result settles. */
  public static final class Wait<T> {
    private final CompletableFuture<T> future = new CompletableFuture<>();
    private final ScheduledExecutorService scheduler;
    private ScheduledFuture<?> deadline;
    private ScheduledFuture<?> nextPoll;

    private Wait(ScheduledExecutorService scheduler) {
      this.scheduler = scheduler;
      future.whenComplete((value, error) -> cancelTimers());
    }

    public CompletableFuture<T> future() {
      return future;
    }

    public void schedulePoll(Runnable poll, long delay, TimeUnit unit) {
      schedule(scheduler, poll, delay, unit, false);
    }

    private void schedule(
        ScheduledExecutorService timers, Runnable task, long delay, TimeUnit unit, boolean expiry) {
      try {
        synchronized (this) {
          if (future.isDone()) {
            return;
          }
          ScheduledFuture<?> timer = timers.schedule(task, delay, unit);
          if (expiry) {
            deadline = timer;
          } else {
            nextPoll = timer;
          }
        }
      } catch (RejectedExecutionException e) {
        future.completeExceptionally(e);
      }
    }

    private synchronized void cancelTimers() {
      if (deadline != null) {
        deadline.cancel(false);
        deadline = null;
      }
      if (nextPoll != null) {
        nextPoll.cancel(false);
        nextPoll = null;
      }
    }
  }
}
