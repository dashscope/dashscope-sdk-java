// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.models;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.resources.AsyncFutures;
import com.alibaba.dashscope.types.models.ModelQuota;
import com.alibaba.dashscope.types.models.QuotaList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** Async variant of {@link ModelLimitsService}. */
public final class ModelLimitsAsyncService {
  private final ModelLimitsService sync;
  private final Executor executor;

  public ModelLimitsAsyncService(ModelLimitsService sync, Executor executor) {
    this.sync = sync;
    this.executor = executor;
  }

  public CompletableFuture<QuotaList> list(String name, String model, int pageNo, int pageSize) {
    return list(name, model, pageNo, pageSize, RequestOptions.NONE);
  }

  public CompletableFuture<QuotaList> list(
      String name, String model, int pageNo, int pageSize, RequestOptions options) {
    return AsyncFutures.supplyAsync(
        () -> {
          QuotaList page = sync.list(name, model, pageNo, pageSize, options);
          // Rebind async-only: a sync advance must refuse, not block a caller thread.
          return page.bindAsyncPagination(
              (no, size) -> list(name, model, no, size, options), pageNo, pageSize);
        },
        executor);
  }

  public CompletableFuture<ModelQuota> get(String model) {
    return get(model, RequestOptions.NONE);
  }

  public CompletableFuture<ModelQuota> get(String model, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.get(model, options), executor);
  }
}
