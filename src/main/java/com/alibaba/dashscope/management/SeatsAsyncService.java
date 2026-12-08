// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.management.types.GetSubscriptionSeatDetailsParams;
import com.alibaba.dashscope.management.types.SeatPage;
import com.alibaba.dashscope.management.types.SeatStats;
import com.alibaba.dashscope.resources.AsyncFutures;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** Async variant of {@link SeatsService}; pages bind async-only pagination. */
public final class SeatsAsyncService {
  private final SeatsService sync;
  private final Executor executor;

  public SeatsAsyncService(SeatsService sync, Executor executor) {
    this.sync = sync;
    this.executor = executor;
  }

  public CompletableFuture<SeatPage> list() {
    return list(null, RequestOptions.NONE);
  }

  public CompletableFuture<SeatPage> list(GetSubscriptionSeatDetailsParams params) {
    return list(params, RequestOptions.NONE);
  }

  public CompletableFuture<SeatPage> list(
      GetSubscriptionSeatDetailsParams params, RequestOptions options) {
    GetSubscriptionSeatDetailsParams p =
        params != null ? params : GetSubscriptionSeatDetailsParams.builder().build();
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
      GetSubscriptionSeatDetailsParams params, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.listRaw(params, options), executor);
  }

  public CompletableFuture<SeatStats> stats() {
    return stats(RequestOptions.NONE);
  }

  public CompletableFuture<SeatStats> stats(RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.stats(options), executor);
  }

  public CompletableFuture<ResponseEnvelope> statsRaw(RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.statsRaw(options), executor);
  }
}
