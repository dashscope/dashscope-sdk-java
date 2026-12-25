// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.management.types.BillingOverview;
import com.alibaba.dashscope.management.types.BillingTrend;
import com.alibaba.dashscope.management.types.GetBillingOverviewParams;
import com.alibaba.dashscope.management.types.GetBillingTrendParams;
import com.alibaba.dashscope.resources.AsyncFutures;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** Async variant of {@link BillingService}. */
public final class BillingAsyncService {
  private final BillingService sync;
  private final Executor executor;

  public BillingAsyncService(BillingService sync, Executor executor) {
    this.sync = sync;
    this.executor = executor;
  }

  public CompletableFuture<BillingOverview> overview() {
    return overview(null, RequestOptions.NONE);
  }

  public CompletableFuture<BillingOverview> overview(GetBillingOverviewParams params) {
    return overview(params, RequestOptions.NONE);
  }

  public CompletableFuture<BillingOverview> overview(
      GetBillingOverviewParams params, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.overview(params, options), executor);
  }

  public CompletableFuture<ResponseEnvelope> overviewRaw(
      GetBillingOverviewParams params, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.overviewRaw(params, options), executor);
  }

  public CompletableFuture<BillingTrend> trend() {
    return trend(null, RequestOptions.NONE);
  }

  public CompletableFuture<BillingTrend> trend(GetBillingTrendParams params) {
    return trend(params, RequestOptions.NONE);
  }

  public CompletableFuture<BillingTrend> trend(
      GetBillingTrendParams params, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.trend(params, options), executor);
  }

  public CompletableFuture<ResponseEnvelope> trendRaw(
      GetBillingTrendParams params, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.trendRaw(params, options), executor);
  }
}
