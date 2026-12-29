// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.management.types.SubscriptionStats;
import com.alibaba.dashscope.resources.AsyncFutures;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** Async variant of {@link SubscriptionService}. */
public final class SubscriptionAsyncService {
  private final SubscriptionService sync;
  private final Executor executor;

  public SubscriptionAsyncService(SubscriptionService sync, Executor executor) {
    this.sync = sync;
    this.executor = executor;
  }

  public CompletableFuture<SubscriptionStats> stats() {
    return stats(RequestOptions.NONE);
  }

  public CompletableFuture<SubscriptionStats> stats(RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.stats(options), executor);
  }

  public CompletableFuture<ResponseEnvelope> statsRaw(RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.statsRaw(options), executor);
  }
}
