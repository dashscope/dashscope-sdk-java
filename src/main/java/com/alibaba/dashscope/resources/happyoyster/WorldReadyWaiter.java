// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.happyoyster;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.errors.ApiTimeoutException;
import com.alibaba.dashscope.errors.DashScopeException;
import com.alibaba.dashscope.resources.AsyncFutures;
import com.alibaba.dashscope.types.happyoyster.HappyOysterValidation;
import com.alibaba.dashscope.types.happyoyster.WorldBuildStatus;
import java.time.Duration;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Non-blocking world-ready polling: scheduler-delayed CompletableFuture chain, fixed interval,
 * isDone guards so close()/cancel() stop the chain (BatchesAsyncService precedent).
 */
final class WorldReadyWaiter {
  private final HappyOysterCore core;
  private final Executor executor;
  private final ScheduledExecutorService scheduler;
  private final AsyncFutures.WaitScope pendingWaits = new AsyncFutures.WaitScope();

  WorldReadyWaiter(HappyOysterCore core, Executor executor, ScheduledExecutorService scheduler) {
    this.core = core;
    this.executor = executor;
    this.scheduler = scheduler;
  }

  CompletableFuture<WorldBuildStatus> wait(
      String encryptedWorldId, Duration interval, Duration timeout, RequestOptions options) {
    String id;
    Duration gap;
    Duration budget;
    try {
      id = HappyOysterValidation.requireId(encryptedWorldId, "encryptedWorldId");
      gap = interval == null ? HappyOysterCore.DEFAULT_WAIT_INTERVAL : interval;
      budget = timeout == null ? HappyOysterCore.DEFAULT_WAIT_TIMEOUT : timeout;
      if (gap.isZero() || gap.isNegative()) {
        throw new IllegalArgumentException("interval must be positive");
      }
      if (budget.isZero() || budget.isNegative()) {
        throw new IllegalArgumentException("timeout must be positive");
      }
    } catch (IllegalArgumentException e) {
      CompletableFuture<WorldBuildStatus> failed = new CompletableFuture<>();
      failed.completeExceptionally(e);
      return failed;
    }
    long start = System.nanoTime();
    long budgetNanos = budget.toNanos();
    AsyncFutures.Wait<WorldBuildStatus> wait =
        pendingWaits.start(
            scheduler,
            "world",
            start,
            budgetNanos,
            elapsed -> HappyOysterCore.waitTimeout(id, elapsed, null));
    schedulePoll(id, gap, options, wait, start, budgetNanos);
    return wait.future();
  }

  private void schedulePoll(
      String id,
      Duration interval,
      RequestOptions options,
      AsyncFutures.Wait<WorldBuildStatus> wait,
      long start,
      long budgetNanos) {
    CompletableFuture<WorldBuildStatus> result = wait.future();
    if (result.isDone()) {
      // close()/cancel() already settled the future: stop the chain instead of polling on
      return;
    }
    long remainingNanos = budgetNanos - (System.nanoTime() - start);
    if (remainingNanos <= 0) {
      result.completeExceptionally(
          HappyOysterCore.waitTimeout(id, System.nanoTime() - start, null));
      return;
    }
    AsyncFutures.supplyAsync(
            () -> {
              if (result.isDone()) {
                throw new CancellationException("world wait already completed");
              }
              // The executor queue can hold this poll past the deadline: re-check before the
              // GET and bound the request to the budget still left when the poll starts.
              long remaining = budgetNanos - (System.nanoTime() - start);
              if (remaining <= 0) {
                result.completeExceptionally(
                    HappyOysterCore.waitTimeout(id, System.nanoTime() - start, null));
                throw new CancellationException("world wait timed out before poll started");
              }
              return core.getWorldBuildStatus(id, core.boundedOptions(options, remaining));
            },
            executor)
        .whenComplete(
            (status, error) -> {
              if (error != null) {
                Throwable cause =
                    error instanceof CompletionException && error.getCause() != null
                        ? error.getCause()
                        : error;
                if (cause instanceof ApiTimeoutException
                    && budgetNanos - (System.nanoTime() - start) <= 0) {
                  result.completeExceptionally(
                      HappyOysterCore.waitTimeout(id, System.nanoTime() - start, cause));
                } else {
                  result.completeExceptionally(cause);
                }
                return;
              }
              if (status.isError() || "ready".equals(status.getStatus())) {
                result.complete(status);
                return;
              }
              if ("failed".equals(status.getStatus())) {
                if (core.raiseOnError()) {
                  result.completeExceptionally(
                      new DashScopeException("world [" + id + "] build failed"));
                } else {
                  result.complete(status);
                }
                return;
              }
              if (result.isDone()) {
                // settled while this poll was in flight (close/cancel): do not reschedule
                return;
              }
              long remaining = budgetNanos - (System.nanoTime() - start);
              if (remaining <= 0) {
                result.completeExceptionally(
                    HappyOysterCore.waitTimeout(id, System.nanoTime() - start, null));
                return;
              }
              long delayMs = Math.min(interval.toMillis(), Duration.ofNanos(remaining).toMillis());
              wait.schedulePoll(
                  () -> schedulePoll(id, interval, options, wait, start, budgetNanos),
                  delayMs,
                  TimeUnit.MILLISECONDS);
            });
  }

  /** Fails in-flight waits so callers never hang; invoked by the async facade's close(). */
  void close() {
    pendingWaits.close();
  }
}
