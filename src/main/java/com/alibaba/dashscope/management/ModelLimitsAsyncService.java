// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.management.types.ListModelLimitsParams;
import com.alibaba.dashscope.management.types.ModelLimit;
import com.alibaba.dashscope.management.types.TokenPage;
import com.alibaba.dashscope.resources.AsyncFutures;
import com.alibaba.dashscope.transport.ResponseEnvelope;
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

  public CompletableFuture<TokenPage<ModelLimit>> list() {
    return list(null, RequestOptions.NONE);
  }

  public CompletableFuture<TokenPage<ModelLimit>> list(ListModelLimitsParams params) {
    return list(params, RequestOptions.NONE);
  }

  public CompletableFuture<TokenPage<ModelLimit>> list(
      ListModelLimitsParams params, RequestOptions options) {
    ListModelLimitsParams p = params != null ? params : ListModelLimitsParams.builder().build();
    return AsyncFutures.supplyAsync(
        () ->
            sync.list(p, options)
                .bindAsyncPagination(
                    token -> list(p.toBuilder().nextToken(token).build(), options)),
        executor);
  }

  public CompletableFuture<ResponseEnvelope> listRaw(
      ListModelLimitsParams params, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.listRaw(params, options), executor);
  }
}
