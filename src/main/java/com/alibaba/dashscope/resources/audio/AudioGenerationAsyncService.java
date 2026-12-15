// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.audio;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.resources.AsyncFutures;
import com.alibaba.dashscope.types.audio.AudioGenerateParams;
import com.alibaba.dashscope.types.audio.AudioGenerationResult;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** Async variant of {@link AudioGenerationService} on the client executor. */
public final class AudioGenerationAsyncService {
  private final AudioGenerationService sync;
  private final Executor executor;

  public AudioGenerationAsyncService(AudioGenerationService sync, Executor executor) {
    this.sync = sync;
    this.executor = executor;
  }

  public CompletableFuture<AudioGenerationResult> generate(AudioGenerateParams params) {
    return generate(params, RequestOptions.NONE);
  }

  public CompletableFuture<AudioGenerationResult> generate(
      AudioGenerateParams params, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.generate(params, options), executor);
  }
}
