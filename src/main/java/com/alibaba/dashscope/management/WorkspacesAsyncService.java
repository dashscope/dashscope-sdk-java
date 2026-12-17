// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.management.types.ListWorkspacesParams;
import com.alibaba.dashscope.management.types.TokenPage;
import com.alibaba.dashscope.management.types.Workspace;
import com.alibaba.dashscope.resources.AsyncFutures;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * Async variant of {@link WorkspacesService}. Pages bind async-only pagination: advancing them goes
 * through {@code nextPageAsync()} / {@code iterPagesAsync()}, never a blocking sync walk.
 */
public final class WorkspacesAsyncService {
  private final WorkspacesService sync;
  private final Executor executor;
  private final WorkspaceModelsAsyncService models;
  private final ModelLimitsAsyncService limits;
  private final ModelPermissionsAsyncService permissions;

  public WorkspacesAsyncService(WorkspacesService sync, Executor executor) {
    this.sync = sync;
    this.executor = executor;
    this.models = new WorkspaceModelsAsyncService(sync.models(), executor);
    this.limits = new ModelLimitsAsyncService(sync.limits(), executor);
    this.permissions = new ModelPermissionsAsyncService(sync.permissions(), executor);
  }

  public WorkspaceModelsAsyncService models() {
    return models;
  }

  public ModelLimitsAsyncService limits() {
    return limits;
  }

  public ModelPermissionsAsyncService permissions() {
    return permissions;
  }

  public CompletableFuture<TokenPage<Workspace>> list() {
    return list(null, RequestOptions.NONE);
  }

  public CompletableFuture<TokenPage<Workspace>> list(ListWorkspacesParams params) {
    return list(params, RequestOptions.NONE);
  }

  public CompletableFuture<TokenPage<Workspace>> list(
      ListWorkspacesParams params, RequestOptions options) {
    ListWorkspacesParams p = params != null ? params : ListWorkspacesParams.builder().build();
    return AsyncFutures.supplyAsync(
        () ->
            sync.list(p, options)
                .bindAsyncPagination(
                    token -> list(p.toBuilder().nextToken(token).build(), options)),
        executor);
  }

  public CompletableFuture<ResponseEnvelope> listRaw(
      ListWorkspacesParams params, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.listRaw(params, options), executor);
  }
}
