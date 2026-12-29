// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.management.types.ApiKey;
import com.alibaba.dashscope.management.types.ListApiKeysParams;
import com.alibaba.dashscope.management.types.TokenPage;
import com.alibaba.dashscope.resources.AsyncFutures;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** Async variant of {@link ApiKeysService}. */
public final class ApiKeysAsyncService {
  private final ApiKeysService sync;
  private final Executor executor;

  public ApiKeysAsyncService(ApiKeysService sync, Executor executor) {
    this.sync = sync;
    this.executor = executor;
  }

  public CompletableFuture<TokenPage<ApiKey>> list() {
    return list(null, RequestOptions.NONE);
  }

  public CompletableFuture<TokenPage<ApiKey>> list(ListApiKeysParams params) {
    return list(params, RequestOptions.NONE);
  }

  public CompletableFuture<TokenPage<ApiKey>> list(
      ListApiKeysParams params, RequestOptions options) {
    ListApiKeysParams p = params != null ? params : ListApiKeysParams.builder().build();
    return AsyncFutures.supplyAsync(
        () ->
            sync.list(p, options)
                .bindAsyncPagination(
                    token -> list(p.toBuilder().nextToken(token).build(), options)),
        executor);
  }

  public CompletableFuture<ResponseEnvelope> listRaw(
      ListApiKeysParams params, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.listRaw(params, options), executor);
  }

  public CompletableFuture<ApiKey> get(long apiKeyId) {
    return get(apiKeyId, RequestOptions.NONE);
  }

  public CompletableFuture<ApiKey> get(long apiKeyId, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.get(apiKeyId, options), executor);
  }

  public CompletableFuture<ResponseEnvelope> getRaw(long apiKeyId, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.getRaw(apiKeyId, options), executor);
  }
}
