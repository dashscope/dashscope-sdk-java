// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.responses;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.resources.AsyncFutures;
import com.alibaba.dashscope.types.common.CursorListParams;
import com.alibaba.dashscope.types.responses.AsyncInputItemList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** Async variant of {@link InputItemsService}. */
public final class InputItemsAsyncService {
  private final InputItemsService sync;
  private final Executor executor;

  public InputItemsAsyncService(InputItemsService sync, Executor executor) {
    this.sync = sync;
    this.executor = executor;
  }

  public CompletableFuture<AsyncInputItemList> list(String responseId) {
    return AsyncFutures.supplyAsync(() -> sync.listAsync(responseId), executor);
  }

  public CompletableFuture<AsyncInputItemList> list(String responseId, CursorListParams params) {
    return list(responseId, params, RequestOptions.NONE);
  }

  public CompletableFuture<AsyncInputItemList> list(
      String responseId, CursorListParams params, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.listAsync(responseId, params, options), executor);
  }
}
