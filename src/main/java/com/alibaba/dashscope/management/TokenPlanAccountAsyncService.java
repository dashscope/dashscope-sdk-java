// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.management.types.TokenPlanAccount;
import com.alibaba.dashscope.resources.AsyncFutures;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** Async variant of {@link TokenPlanAccountService}. */
public final class TokenPlanAccountAsyncService {
  private final TokenPlanAccountService sync;
  private final Executor executor;

  public TokenPlanAccountAsyncService(TokenPlanAccountService sync, Executor executor) {
    this.sync = sync;
    this.executor = executor;
  }

  public CompletableFuture<TokenPlanAccount> get() {
    return get(RequestOptions.NONE);
  }

  public CompletableFuture<TokenPlanAccount> get(RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.get(options), executor);
  }

  public CompletableFuture<ResponseEnvelope> getRaw(RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.getRaw(options), executor);
  }
}
