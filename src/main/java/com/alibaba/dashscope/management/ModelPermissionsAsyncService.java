// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.management.types.ListModelPermissionsParams;
import com.alibaba.dashscope.management.types.ModelPermission;
import com.alibaba.dashscope.management.types.TokenPage;
import com.alibaba.dashscope.resources.AsyncFutures;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** Async variant of {@link ModelPermissionsService}; {@code workspaceId} stays required. */
public final class ModelPermissionsAsyncService {
  private final ModelPermissionsService sync;
  private final Executor executor;

  public ModelPermissionsAsyncService(ModelPermissionsService sync, Executor executor) {
    this.sync = sync;
    this.executor = executor;
  }

  public CompletableFuture<TokenPage<ModelPermission>> list(ListModelPermissionsParams params) {
    return list(params, RequestOptions.NONE);
  }

  public CompletableFuture<TokenPage<ModelPermission>> list(
      ListModelPermissionsParams params, RequestOptions options) {
    ListModelPermissionsParams p =
        params != null ? params : ListModelPermissionsParams.builder().build();
    return AsyncFutures.supplyAsync(
        () ->
            sync.list(p, options)
                .bindAsyncPagination(
                    token -> list(p.toBuilder().nextToken(token).build(), options)),
        executor);
  }

  public CompletableFuture<ResponseEnvelope> listRaw(
      ListModelPermissionsParams params, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.listRaw(params, options), executor);
  }
}
