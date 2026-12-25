// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.batches;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.resources.AsyncFutures;
import com.alibaba.dashscope.types.batches.BatchFile;
import com.alibaba.dashscope.types.batches.BatchFile.FileDeletion;
import com.alibaba.dashscope.types.batches.BatchFileListParams;
import com.alibaba.dashscope.types.batches.BatchFileUploadParams;
import com.alibaba.dashscope.types.batches.FileContent;
import com.alibaba.dashscope.types.common.AsyncCursorPage;
import com.alibaba.dashscope.types.common.CursorPage;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** Async variant of {@link BatchFilesService}; list pages carry an executor-backed fetcher. */
public final class BatchFilesAsyncService {
  private final BatchFilesService sync;
  private final Executor executor;

  public BatchFilesAsyncService(BatchFilesService sync, Executor executor) {
    this.sync = sync;
    this.executor = executor;
  }

  public CompletableFuture<BatchFile> upload(BatchFileUploadParams params) {
    return upload(params, RequestOptions.NONE);
  }

  public CompletableFuture<BatchFile> upload(BatchFileUploadParams params, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.upload(params, options), executor);
  }

  public CompletableFuture<FileContent> content(String fileId) {
    return content(fileId, RequestOptions.NONE);
  }

  public CompletableFuture<FileContent> content(String fileId, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.content(fileId, options), executor);
  }

  public CompletableFuture<BatchFile> get(String fileId) {
    return get(fileId, RequestOptions.NONE);
  }

  public CompletableFuture<BatchFile> get(String fileId, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.get(fileId, options), executor);
  }

  public CompletableFuture<FileDeletion> delete(String fileId) {
    return delete(fileId, RequestOptions.NONE);
  }

  public CompletableFuture<FileDeletion> delete(String fileId, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.delete(fileId, options), executor);
  }

  public CompletableFuture<AsyncCursorPage<BatchFile>> list(BatchFileListParams params) {
    return list(params, RequestOptions.NONE);
  }

  public CompletableFuture<AsyncCursorPage<BatchFile>> list(
      BatchFileListParams params, RequestOptions options) {
    BatchFileListParams p = params == null ? BatchFileListParams.builder().build() : params;
    return AsyncFutures.supplyAsync(() -> sync.list(p, options), executor)
        .thenApply(page -> toAsync(page, p, options));
  }

  private AsyncCursorPage<BatchFile> toAsync(
      CursorPage<BatchFile> page, BatchFileListParams params, RequestOptions options) {
    AsyncCursorPage<BatchFile> async =
        new AsyncCursorPage<>(
            page.getData(),
            page.isHasMore(),
            page.getObject(),
            cursor -> {
              BatchFileListParams nextParams = params.toBuilder().after(cursor).build();
              return AsyncFutures.supplyAsync(() -> sync.list(nextParams, options), executor)
                  .thenApply(next -> toAsync(next, nextParams, options));
            },
            BatchFile::getId);
    async.fillEnvelope(
        page.getRequestId(),
        page.getStatusCode(),
        page.getCode(),
        page.getMessage(),
        page.getHeaders());
    return async;
  }
}
