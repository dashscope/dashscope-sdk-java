// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.finetunes;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.resources.AsyncFutures;
import com.alibaba.dashscope.types.finetunes.CompressTemplateList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** Async variant of {@link CompressTemplatesService}. */
public final class CompressTemplatesAsyncService {
  private final CompressTemplatesService sync;
  private final Executor executor;

  public CompressTemplatesAsyncService(CompressTemplatesService sync, Executor executor) {
    this.sync = sync;
    this.executor = executor;
  }

  public CompletableFuture<CompressTemplateList> list() {
    return list(null, null, RequestOptions.NONE);
  }

  public CompletableFuture<CompressTemplateList> list(String model, String lang) {
    return list(model, lang, RequestOptions.NONE);
  }

  public CompletableFuture<CompressTemplateList> list(
      String model, String lang, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.list(model, lang, options), executor);
  }
}
