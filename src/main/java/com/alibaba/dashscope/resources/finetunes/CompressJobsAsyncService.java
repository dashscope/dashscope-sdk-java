// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.finetunes;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.errors.ApiTimeoutException;
import com.alibaba.dashscope.resources.AsyncFutures;
import com.alibaba.dashscope.types.common.JobStatus;
import com.alibaba.dashscope.types.finetunes.CompressJob;
import com.alibaba.dashscope.types.finetunes.CompressJobCreateParams;
import com.alibaba.dashscope.types.finetunes.CompressJobList;
import com.alibaba.dashscope.types.finetunes.CompressJobListParams;
import com.alibaba.dashscope.types.finetunes.JobLogs;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Async variant of {@link CompressJobsService}. {@code wait} re-polls through a scheduler-delayed
 * CompletableFuture chain: no pool thread sleeps between polls; single polls run on the client
 * executor. A null scheduler (legacy 2-arg wiring) falls back to a blocking sync wait on the
 * executor.
 */
public final class CompressJobsAsyncService {
  private final CompressJobsService sync;
  private final Executor executor;
  private final ScheduledExecutorService scheduler;
  private final long initialPollMs;
  private final long maxPollMs;
  private final Set<CompletableFuture<CompressJob>> pendingWaits = ConcurrentHashMap.newKeySet();

  public CompressJobsAsyncService(
      CompressJobsService sync, Executor executor, ScheduledExecutorService scheduler) {
    this(sync, executor, scheduler, 1000, 8000);
  }

  CompressJobsAsyncService(
      CompressJobsService sync,
      Executor executor,
      ScheduledExecutorService scheduler,
      long initialPollMs,
      long maxPollMs) {
    this.sync = sync;
    this.executor = executor;
    this.scheduler = scheduler;
    this.initialPollMs = initialPollMs;
    this.maxPollMs = maxPollMs;
  }

  public CompletableFuture<CompressJob> create(
      CompressJobCreateParams params, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.create(params, options), executor);
  }

  public CompletableFuture<CompressJob> get(String jobId, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.get(jobId, options), executor);
  }

  public CompletableFuture<CompressJob> fetch(String jobId, RequestOptions options) {
    return get(jobId, options);
  }

  public CompletableFuture<CompressJobList> list(
      CompressJobListParams params, RequestOptions options) {
    CompressJobListParams p = params == null ? CompressJobListParams.builder().build() : params;
    return AsyncFutures.supplyAsync(() -> sync.list(p, options), executor)
        .thenApply(
            page ->
                page.bindAsyncPagination(
                    (no, size) -> list(p.toBuilder().pageNo(no).pageSize(size).build(), options),
                    p.getPageNo(),
                    p.getPageSize()));
  }

  public CompletableFuture<JobStatus> cancel(String jobId, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.cancel(jobId, options), executor);
  }

  public CompletableFuture<JobStatus> delete(String jobId, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.delete(jobId, options), executor);
  }

  public CompletableFuture<JobLogs> logs(String jobId, RequestOptions options) {
    return logs(jobId, 0, 100, options);
  }

  public CompletableFuture<JobLogs> logs(
      String jobId, int offset, int lines, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.logs(jobId, offset, lines, options), executor);
  }

  public CompletableFuture<CompressJob> wait(String jobId, RequestOptions options) {
    return wait(jobId, CompressJobsService.DEFAULT_WAIT_TIMEOUT, options);
  }

  public CompletableFuture<CompressJob> wait(
      String jobId, Duration waitTimeout, RequestOptions options) {
    // Same gate as the sync wait, applied before any budget logic: a zero budget must not
    // turn an invalid id into a timeout, and both scheduler wirings report the same messages.
    try {
      CompressJobsService.requireRawJobId(jobId);
    } catch (IllegalArgumentException e) {
      CompletableFuture<CompressJob> failed = new CompletableFuture<>();
      failed.completeExceptionally(e);
      return failed;
    }
    if (scheduler == null) {
      // Legacy wiring without a scheduler: block a pool thread in the sync wait instead.
      return AsyncFutures.supplyAsync(() -> sync.wait(jobId, waitTimeout, options), executor);
    }
    CompletableFuture<CompressJob> result = new CompletableFuture<>();
    pendingWaits.add(result);
    result.whenComplete((job, error) -> pendingWaits.remove(result));
    long budgetNanos =
        (waitTimeout == null ? CompressJobsService.DEFAULT_WAIT_TIMEOUT : waitTimeout).toNanos();
    schedulePoll(jobId, options, result, System.nanoTime(), budgetNanos, initialPollMs);
    return result;
  }

  public CompletableFuture<CompressJob> wait(
      CompressJob job, Duration waitTimeout, RequestOptions options) {
    if (job == null) {
      CompletableFuture<CompressJob> failed = new CompletableFuture<>();
      failed.completeExceptionally(new IllegalArgumentException("compress job required"));
      return failed;
    }
    return wait(job.getJobId(), waitTimeout, options);
  }

  private void schedulePoll(
      String jobId,
      RequestOptions options,
      CompletableFuture<CompressJob> result,
      long start,
      long budgetNanos,
      long pollMs) {
    if (result.isDone()) {
      // close()/cancel() already settled the future: stop the chain instead of polling on
      return;
    }
    long remainingNanos = budgetNanos - (System.nanoTime() - start);
    if (remainingNanos <= 0) {
      result.completeExceptionally(
          CompressJobsService.waitTimeout(jobId, System.nanoTime() - start));
      return;
    }
    RequestOptions bounded = boundedOptions(options, remainingNanos);
    AsyncFutures.supplyAsync(() -> sync.get(jobId, bounded), executor)
        .whenComplete(
            (job, error) -> {
              if (error != null) {
                Throwable cause =
                    error instanceof CompletionException && error.getCause() != null
                        ? error.getCause()
                        : error;
                if (cause instanceof ApiTimeoutException
                    && budgetNanos - (System.nanoTime() - start) <= 0) {
                  result.completeExceptionally(
                      CompressJobsService.waitTimeout(jobId, System.nanoTime() - start, cause));
                } else {
                  result.completeExceptionally(cause);
                }
                return;
              }
              if (job.isError() || job.isFinished()) {
                try {
                  result.complete(
                      CompressJobsService.checkTerminal(job, jobId, sync.raiseOnError()));
                } catch (RuntimeException e) {
                  result.completeExceptionally(e);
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
                    CompressJobsService.waitTimeout(jobId, System.nanoTime() - start));
                return;
              }
              long delayMs = Math.min(pollMs, Duration.ofNanos(remaining).toMillis());
              long nextPollMs = Math.min(pollMs * 2, maxPollMs);
              try {
                scheduler.schedule(
                    () -> schedulePoll(jobId, options, result, start, budgetNanos, nextPollMs),
                    delayMs,
                    TimeUnit.MILLISECONDS);
              } catch (RejectedExecutionException e) {
                // scheduler shut down mid-wait: fail the future instead of swallowing the rejection
                result.completeExceptionally(e);
              }
            });
  }

  /**
   * Fails in-flight {@code wait} futures so callers never hang; invoked by the client's close().
   */
  public void close() {
    for (CompletableFuture<CompressJob> pending : pendingWaits) {
      pending.completeExceptionally(
          new IllegalStateException("client closed while waiting for compress job"));
    }
    pendingWaits.clear();
  }

  private RequestOptions boundedOptions(RequestOptions options, long remainingNanos) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    Duration remaining = Duration.ofNanos(Math.max(1_000_000L, remainingNanos));
    Duration configured = opts.getTimeout() != null ? opts.getTimeout() : sync.defaultTimeout();
    Duration bounded = configured.compareTo(remaining) <= 0 ? configured : remaining;
    return opts.toBuilder().timeout(bounded).build();
  }
}
