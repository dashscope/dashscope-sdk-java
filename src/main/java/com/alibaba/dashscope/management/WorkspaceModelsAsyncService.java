// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.management.types.ListModelsParams;
import com.alibaba.dashscope.management.types.ManagementModel;
import com.alibaba.dashscope.management.types.TokenPage;
import com.alibaba.dashscope.resources.AsyncFutures;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** Async variant of {@link WorkspaceModelsService}. */
public final class WorkspaceModelsAsyncService {
  private final WorkspaceModelsService sync;
  private final Executor executor;

  public WorkspaceModelsAsyncService(WorkspaceModelsService sync, Executor executor) {
    this.sync = sync;
    this.executor = executor;
  }

  public CompletableFuture<TokenPage<ManagementModel>> list() {
    return list(null, RequestOptions.NONE);
  }

  public CompletableFuture<TokenPage<ManagementModel>> list(ListModelsParams params) {
    return list(params, RequestOptions.NONE);
  }

  public CompletableFuture<TokenPage<ManagementModel>> list(
      ListModelsParams params, RequestOptions options) {
    ListModelsParams p = params != null ? params : ListModelsParams.builder().build();
    return AsyncFutures.supplyAsync(
        () ->
            sync.list(p, options)
                .bindAsyncPagination(
                    token -> list(p.toBuilder().nextToken(token).build(), options)),
        executor);
  }

  public CompletableFuture<ResponseEnvelope> listRaw(
      ListModelsParams params, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.listRaw(params, options), executor);
  }
}
