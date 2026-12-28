// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.jobs;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.resources.AsyncFutures;
import com.alibaba.dashscope.types.common.Page;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Async variant of {@link JobsService}. */
public final class JobsAsyncService {
  private final JobsService sync;
  private final Executor executor;
  private final ScheduledExecutorService waitScheduler;
  private final AsyncFutures.WaitScope pendingWaits = new AsyncFutures.WaitScope();

  public JobsAsyncService(JobsService sync, Executor executor) {
    this(sync, executor, null);
  }

  /** Use a caller-owned scheduler for delays between individual poll requests. */
  JobsAsyncService(JobsService sync, Executor executor, ScheduledExecutorService waitScheduler) {
    this.sync = sync;
    this.executor = executor;
    this.waitScheduler = waitScheduler;
  }

  public CompletableFuture<Job> create(String servicePath, JsonNode body, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.create(servicePath, body, options), executor);
  }

  public CompletableFuture<Job> create(
      String servicePath, JsonNode body, Map<String, String> extraHeaders, RequestOptions options) {
    return AsyncFutures.supplyAsync(
        () -> sync.create(servicePath, body, extraHeaders, options), executor);
  }

  public CompletableFuture<Job> fetch(String taskId, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.fetch(taskId, options), executor);
  }

  public CompletableFuture<Job> wait(String taskId, RequestOptions options) {
    return wait(taskId, null, options);
  }

  public CompletableFuture<Job> wait(String taskId, Duration waitTimeout, RequestOptions options) {
    if (waitScheduler == null) {
      return AsyncFutures.supplyAsync(() -> sync.wait(taskId, waitTimeout, options), executor);
    }

    long timeoutNanos;
    try {
      timeoutNanos = JobsService.waitBudgetNanos(waitTimeout);
    } catch (ArithmeticException e) {
      CompletableFuture<Job> failed = new CompletableFuture<>();
      failed.completeExceptionally(e);
      return failed;
    }
    long start = System.nanoTime();
    AsyncFutures.Wait<Job> wait =
        pendingWaits.start(
            waitScheduler,
            "task",
            start,
            timeoutNanos,
            elapsed -> JobsService.waitTimeout(taskId, elapsed));
    new ScheduledWait(taskId, options, timeoutNanos, start, wait).poll(JobsService.INITIAL_POLL_MS);
    return wait.future();
  }

  public CompletableFuture<Job> cancel(String taskId, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.cancel(taskId, options), executor);
  }

  public CompletableFuture<Page<Job>> list(Map<String, String> query, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.list(query, options), executor);
  }

  void closeWaits() {
    pendingWaits.close();
  }

  private final class ScheduledWait {
    private final String taskId;
    private final RequestOptions options;
    private final long timeoutNanos;
    private final long start;
    private final AsyncFutures.Wait<Job> wait;
    private final CompletableFuture<Job> result;

    ScheduledWait(
        String taskId,
        RequestOptions options,
        long timeoutNanos,
        long start,
        AsyncFutures.Wait<Job> wait) {
      this.taskId = taskId;
      this.options = options;
      this.timeoutNanos = timeoutNanos;
      this.start = start;
      this.wait = wait;
      this.result = wait.future();
    }

    void poll(long delayMs) {
      if (result.isDone()) {
        return;
      }
      long elapsed = System.nanoTime() - start;
      if (timeoutNanos <= elapsed) {
        result.completeExceptionally(JobsService.waitTimeout(taskId, elapsed));
        return;
      }
      AsyncFutures.supplyAsync(
              // A wait can also finish after dispatch but before the executor starts this poll.
              () -> {
                if (result.isDone()) {
                  return null;
                }
                // The executor queue can hold this poll past the deadline: fail without a GET.
                long elapsedNow = System.nanoTime() - start;
                if (timeoutNanos <= elapsedNow) {
                  result.completeExceptionally(JobsService.waitTimeout(taskId, elapsedNow));
                  return null;
                }
                return sync.poll(taskId, options, timeoutNanos, start);
              },
              executor)
          .whenComplete(
              (job, error) -> {
                if (result.isDone()) {
                  return;
                }
                if (error != null) {
                  result.completeExceptionally(error);
                } else if (sync.isWaitTerminal(job)) {
                  result.complete(job);
                } else {
                  scheduleNext(delayMs);
                }
              });
    }

    private void scheduleNext(long delayMs) {
      long elapsed = System.nanoTime() - start;
      long remaining = timeoutNanos - elapsed;
      if (remaining <= 0) {
        result.completeExceptionally(JobsService.waitTimeout(taskId, elapsed));
        return;
      }
      long nextDelay = Math.min(delayMs * 2, JobsService.MAX_POLL_MS);
      wait.schedulePoll(
          () -> poll(nextDelay),
          Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(delayMs)),
          TimeUnit.NANOSECONDS);
    }
  }
}
