// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.openai;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.resources.AsyncFutures;
import com.alibaba.dashscope.types.openai.OpenAiImageGenerateParams;
import com.alibaba.dashscope.types.openai.OpenAiImageResponse;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** Async variant of {@link OpenAiImagesService}. */
public final class OpenAiImagesAsyncService {
  private final OpenAiImagesService sync;
  private final Executor executor;

  public OpenAiImagesAsyncService(OpenAiImagesService sync, Executor executor) {
    this.sync = sync;
    this.executor = executor;
  }

  public CompletableFuture<OpenAiImageResponse> generate(OpenAiImageGenerateParams params) {
    return generate(params, RequestOptions.NONE);
  }

  public CompletableFuture<OpenAiImageResponse> generate(
      OpenAiImageGenerateParams params, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.generate(params, options), executor);
  }
}
