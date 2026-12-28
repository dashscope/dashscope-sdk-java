// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.batches;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.errors.ApiTimeoutException;
import com.alibaba.dashscope.resources.AsyncFutures;
import com.alibaba.dashscope.types.batches.Batch;
import com.alibaba.dashscope.types.batches.BatchCreateParams;
import com.alibaba.dashscope.types.batches.BatchListParams;
import com.alibaba.dashscope.types.batches.FileContent;
import com.alibaba.dashscope.types.common.AsyncCursorPage;
import com.alibaba.dashscope.types.common.CursorPage;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Async variant of {@link BatchesService}. {@code wait} re-polls through a scheduler-delayed
 * CompletableFuture chain (spec §5.4): no pool thread sleeps between polls; single polls run on the
 * client executor.
 */
public final class BatchesAsyncService {
  private final BatchesService sync;
  private final Executor executor;
  private final ScheduledExecutorService scheduler;
  private final BatchFilesAsyncService files;
  private final long initialPollMs;
  private final long maxPollMs;
  private final AsyncFutures.WaitScope pendingWaits = new AsyncFutures.WaitScope();

  public BatchesAsyncService(
      BatchesService sync, Executor executor, ScheduledExecutorService scheduler) {
    this(sync, executor, scheduler, 1000, 8000);
  }

  BatchesAsyncService(
      BatchesService sync,
      Executor executor,
      ScheduledExecutorService scheduler,
      long initialPollMs,
      long maxPollMs) {
    this.sync = sync;
    this.executor = executor;
    this.scheduler = scheduler;
    this.files = new BatchFilesAsyncService(sync.files(), executor);
    this.initialPollMs = initialPollMs;
    this.maxPollMs = maxPollMs;
  }

  public BatchFilesAsyncService files() {
    return files;
  }

  public CompletableFuture<Batch> create(BatchCreateParams params) {
    return create(params, RequestOptions.NONE);
  }

  public CompletableFuture<Batch> create(BatchCreateParams params, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.create(params, options), executor);
  }

  public CompletableFuture<Batch> get(String batchId) {
    return get(batchId, RequestOptions.NONE);
  }

  public CompletableFuture<Batch> get(String batchId, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.get(batchId, options), executor);
  }

  public CompletableFuture<Batch> cancel(String batchId) {
    return cancel(batchId, RequestOptions.NONE);
  }

  public CompletableFuture<Batch> cancel(String batchId, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.cancel(batchId, options), executor);
  }

  public CompletableFuture<AsyncCursorPage<Batch>> list(BatchListParams params) {
    return list(params, RequestOptions.NONE);
  }

  public CompletableFuture<AsyncCursorPage<Batch>> list(
      BatchListParams params, RequestOptions options) {
    BatchListParams p = params == null ? BatchListParams.builder().build() : params;
    return AsyncFutures.supplyAsync(() -> sync.list(p, options), executor)
        .thenApply(page -> toAsync(page, p, options));
  }

  private AsyncCursorPage<Batch> toAsync(
      CursorPage<Batch> page, BatchListParams params, RequestOptions options) {
    AsyncCursorPage<Batch> async =
        new AsyncCursorPage<>(
            page.getData(),
            page.isHasMore(),
            page.getObject(),
            page.getFirstId(),
            page.getLastId(),
            cursor -> {
              BatchListParams nextParams = copyWithAfter(params, cursor);
              return AsyncFutures.supplyAsync(() -> sync.list(nextParams, options), executor)
                  .thenApply(next -> toAsync(next, nextParams, options));
            },
            Batch::getId);
    async.fillEnvelope(
        page.getRequestId(),
        page.getStatusCode(),
        page.getCode(),
        page.getMessage(),
        page.getHeaders());
    return async;
  }

  private static BatchListParams copyWithAfter(BatchListParams params, String cursor) {
    BatchListParams.Builder b =
        BatchListParams.builder()
            .after(cursor)
            .limit(params.getLimit())
            .dsName(params.getDsName())
            .createBefore(params.getCreateBefore())
            .createAfter(params.getCreateAfter());
    if (params.getInputFileIds() != null) {
      b.inputFileIds(params.getInputFileIds());
    }
    if (params.getStatus() != null) {
      b.status(params.getStatus());
    }
    return b.build();
  }

  /** Local validation, no network — a plain method on the async service too (spec §4.5). */
  public int validateInput(Path filePath) {
    return sync.validateInput(filePath);
  }

  public int validateInput(Path filePath, String endpoint) {
    return sync.validateInput(filePath, endpoint);
  }

  public CompletableFuture<FileContent> downloadOutput(String batchId) {
    return downloadOutput(batchId, RequestOptions.NONE);
  }

  public CompletableFuture<FileContent> downloadOutput(String batchId, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.downloadOutput(batchId, options), executor);
  }

  public CompletableFuture<FileContent> downloadOutput(Batch batch) {
    return downloadOutput(batch, RequestOptions.NONE);
  }

  public CompletableFuture<FileContent> downloadOutput(Batch batch, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.downloadOutput(batch, options), executor);
  }

  public CompletableFuture<FileContent> downloadError(String batchId) {
    return downloadError(batchId, RequestOptions.NONE);
  }

  public CompletableFuture<FileContent> downloadError(String batchId, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.downloadError(batchId, options), executor);
  }

  public CompletableFuture<FileContent> downloadError(Batch batch) {
    return downloadError(batch, RequestOptions.NONE);
  }

  public CompletableFuture<FileContent> downloadError(Batch batch, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.downloadError(batch, options), executor);
  }

  public CompletableFuture<Batch> wait(String batchId) {
    return wait(batchId, BatchesService.DEFAULT_WAIT_TIMEOUT, RequestOptions.NONE);
  }

  public CompletableFuture<Batch> wait(String batchId, Duration waitTimeout) {
    return wait(batchId, waitTimeout, RequestOptions.NONE);
  }

  public CompletableFuture<Batch> wait(String batchId, RequestOptions options) {
    return wait(batchId, BatchesService.DEFAULT_WAIT_TIMEOUT, options);
  }

  public CompletableFuture<Batch> wait(
      String batchId, Duration waitTimeout, RequestOptions options) {
    String id;
    try {
      id = BatchesService.requireRawBatchId(batchId);
    } catch (IllegalArgumentException e) {
      CompletableFuture<Batch> failed = new CompletableFuture<>();
      failed.completeExceptionally(e);
      return failed;
    }
    long budgetNanos =
        (waitTimeout == null ? BatchesService.DEFAULT_WAIT_TIMEOUT : waitTimeout).toNanos();
    long start = System.nanoTime();
    AsyncFutures.Wait<Batch> wait =
        pendingWaits.start(
            scheduler,
            "batch",
            start,
            budgetNanos,
            elapsed -> BatchesService.waitTimeout(id, elapsed));
    schedulePoll(id, options, wait, start, budgetNanos, initialPollMs);
    return wait.future();
  }

  public CompletableFuture<Batch> wait(Batch batch) {
    return wait(batch, BatchesService.DEFAULT_WAIT_TIMEOUT, RequestOptions.NONE);
  }

  public CompletableFuture<Batch> wait(Batch batch, Duration waitTimeout) {
    return wait(batch, waitTimeout, RequestOptions.NONE);
  }

  public CompletableFuture<Batch> wait(Batch batch, RequestOptions options) {
    return wait(batch, BatchesService.DEFAULT_WAIT_TIMEOUT, options);
  }

  public CompletableFuture<Batch> wait(Batch batch, Duration waitTimeout, RequestOptions options) {
    if (batch == null) {
      CompletableFuture<Batch> failed = new CompletableFuture<>();
      failed.completeExceptionally(new IllegalArgumentException("batch must be set"));
      return failed;
    }
    return wait(batch.getId(), waitTimeout, options);
  }

  private void schedulePoll(
      String batchId,
      RequestOptions options,
      AsyncFutures.Wait<Batch> wait,
      long start,
      long budgetNanos,
      long pollMs) {
    CompletableFuture<Batch> result = wait.future();
    if (result.isDone()) {
      // close()/cancel() already settled the future: stop the chain instead of polling on
      return;
    }
    long remainingNanos = budgetNanos - (System.nanoTime() - start);
    if (remainingNanos <= 0) {
      result.completeExceptionally(BatchesService.waitTimeout(batchId, System.nanoTime() - start));
      return;
    }
    AsyncFutures.supplyAsync(
            () -> {
              if (result.isDone()) {
                throw new CancellationException("batch wait already completed");
              }
              // The executor queue can hold this poll past the deadline: re-check before the
              // GET and bound the request to the budget still left when the poll starts.
              long remaining = budgetNanos - (System.nanoTime() - start);
              if (remaining <= 0) {
                result.completeExceptionally(
                    BatchesService.waitTimeout(batchId, System.nanoTime() - start));
                throw new CancellationException("batch wait timed out before poll started");
              }
              return sync.get(batchId, boundedOptions(options, remaining));
            },
            executor)
        .whenComplete(
            (batch, error) -> {
              if (error != null) {
                Throwable cause =
                    error instanceof CompletionException && error.getCause() != null
                        ? error.getCause()
                        : error;
                if (cause instanceof ApiTimeoutException
                    && budgetNanos - (System.nanoTime() - start) <= 0) {
                  result.completeExceptionally(
                      BatchesService.waitTimeout(batchId, System.nanoTime() - start, cause));
                } else {
                  result.completeExceptionally(cause);
                }
                return;
              }
              if (batch.isError() || batch.isFinished()) {
                try {
                  result.complete(BatchesService.terminal(batch, sync.raiseOnError()));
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
                    BatchesService.waitTimeout(batchId, System.nanoTime() - start));
                return;
              }
              long delayMs = Math.min(pollMs, Duration.ofNanos(remaining).toMillis());
              long nextPollMs = Math.min(pollMs * 2, maxPollMs);
              wait.schedulePoll(
                  () -> schedulePoll(batchId, options, wait, start, budgetNanos, nextPollMs),
                  delayMs,
                  TimeUnit.MILLISECONDS);
            });
  }

  /**
   * Fails in-flight {@code wait} futures so callers never hang; invoked by the client's close().
   */
  public void close() {
    pendingWaits.close();
  }

  private RequestOptions boundedOptions(RequestOptions options, long remainingNanos) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    Duration remaining = Duration.ofNanos(Math.max(1_000_000L, remainingNanos));
    Duration configured = opts.getTimeout() != null ? opts.getTimeout() : sync.defaultTimeout();
    Duration bounded = configured.compareTo(remaining) <= 0 ? configured : remaining;
    return opts.toBuilder().timeout(bounded).build();
  }
}
