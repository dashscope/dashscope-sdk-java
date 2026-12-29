// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.management.types.ListSubscriptionSharedPackagesParams;
import com.alibaba.dashscope.management.types.SharedPackagePage;
import com.alibaba.dashscope.resources.AsyncFutures;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** Async variant of {@link SharedPackagesService}; pages bind async-only pagination. */
public final class SharedPackagesAsyncService {
  private final SharedPackagesService sync;
  private final Executor executor;

  public SharedPackagesAsyncService(SharedPackagesService sync, Executor executor) {
    this.sync = sync;
    this.executor = executor;
  }

  public CompletableFuture<SharedPackagePage> list() {
    return list(null, RequestOptions.NONE);
  }

  public CompletableFuture<SharedPackagePage> list(ListSubscriptionSharedPackagesParams params) {
    return list(params, RequestOptions.NONE);
  }

  public CompletableFuture<SharedPackagePage> list(
      ListSubscriptionSharedPackagesParams params, RequestOptions options) {
    ListSubscriptionSharedPackagesParams p =
        params != null ? params : ListSubscriptionSharedPackagesParams.builder().build();
    return AsyncFutures.supplyAsync(
        () ->
            sync.list(p, options)
                .bindAsyncPagination(
                    (no, size) -> list(p.toBuilder().pageNo(no).pageSize(size).build(), options),
                    p.getPageNo(),
                    p.getPageSize()),
        executor);
  }

  public CompletableFuture<ResponseEnvelope> listRaw(
      ListSubscriptionSharedPackagesParams params, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.listRaw(params, options), executor);
  }
}
