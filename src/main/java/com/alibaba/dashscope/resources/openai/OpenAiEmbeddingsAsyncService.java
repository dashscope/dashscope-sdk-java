// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.openai;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.resources.AsyncFutures;
import com.alibaba.dashscope.types.openai.OpenAiEmbeddingCreateParams;
import com.alibaba.dashscope.types.openai.OpenAiEmbeddingResponse;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** Async variant of {@link OpenAiEmbeddingsService}. */
public final class OpenAiEmbeddingsAsyncService {
  private final OpenAiEmbeddingsService sync;
  private final Executor executor;

  public OpenAiEmbeddingsAsyncService(OpenAiEmbeddingsService sync, Executor executor) {
    this.sync = sync;
    this.executor = executor;
  }

  public CompletableFuture<OpenAiEmbeddingResponse> create(OpenAiEmbeddingCreateParams params) {
    return create(params, RequestOptions.NONE);
  }

  public CompletableFuture<OpenAiEmbeddingResponse> create(
      OpenAiEmbeddingCreateParams params, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.create(params, options), executor);
  }
}
