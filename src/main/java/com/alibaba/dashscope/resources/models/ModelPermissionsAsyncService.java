// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.models;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.resources.AsyncFutures;
import com.alibaba.dashscope.types.models.ModelPermission;
import com.alibaba.dashscope.types.models.PermissionList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** Async variant of {@link ModelPermissionsService}. */
public final class ModelPermissionsAsyncService {
  private final ModelPermissionsService sync;
  private final Executor executor;

  public ModelPermissionsAsyncService(ModelPermissionsService sync, Executor executor) {
    this.sync = sync;
    this.executor = executor;
  }

  public CompletableFuture<PermissionList> list(
      String name,
      String model,
      String authorizationScope,
      String action,
      int pageNo,
      int pageSize) {
    return list(name, model, authorizationScope, action, pageNo, pageSize, RequestOptions.NONE);
  }

  public CompletableFuture<PermissionList> list(
      String name,
      String model,
      String authorizationScope,
      String action,
      int pageNo,
      int pageSize,
      RequestOptions options) {
    return AsyncFutures.supplyAsync(
        () -> {
          PermissionList page =
              sync.list(name, model, authorizationScope, action, pageNo, pageSize, options);
          // Rebind async-only: a sync advance must refuse, not block a caller thread.
          return page.bindAsyncPagination(
              (no, size) -> list(name, model, authorizationScope, action, no, size, options),
              pageNo,
              pageSize);
        },
        executor);
  }

  public CompletableFuture<ModelPermission> get(String model) {
    return get(model, RequestOptions.NONE);
  }

  public CompletableFuture<ModelPermission> get(String model, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.get(model, options), executor);
  }
}
