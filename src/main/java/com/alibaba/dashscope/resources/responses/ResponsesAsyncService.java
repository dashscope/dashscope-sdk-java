// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.responses;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.resources.AsyncFutures;
import com.alibaba.dashscope.resources.RxStreams;
import com.alibaba.dashscope.types.responses.ResponseCreateParams;
import com.alibaba.dashscope.types.responses.ResponseDeleted;
import com.alibaba.dashscope.types.responses.ResponseStreamEvent;
import com.alibaba.dashscope.types.responses.StoredResponse;
import io.reactivex.Flowable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** Async variant of {@link ResponsesService}. */
public final class ResponsesAsyncService {
  private final ResponsesService sync;
  private final Executor executor;
  private final InputItemsAsyncService inputItems;

  public ResponsesAsyncService(ResponsesService sync, Executor executor) {
    this.sync = sync;
    this.executor = executor;
    this.inputItems = new InputItemsAsyncService(sync.inputItems(), executor);
  }

  public CompletableFuture<StoredResponse> create(ResponseCreateParams params) {
    return create(params, RequestOptions.NONE);
  }

  public CompletableFuture<StoredResponse> create(
      ResponseCreateParams params, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.create(params, options), executor);
  }

  public CompletableFuture<StoredResponse> get(String responseId) {
    return get(responseId, RequestOptions.NONE);
  }

  public CompletableFuture<StoredResponse> get(String responseId, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.get(responseId, options), executor);
  }

  public CompletableFuture<ResponseDeleted> delete(String responseId) {
    return delete(responseId, RequestOptions.NONE);
  }

  public CompletableFuture<ResponseDeleted> delete(String responseId, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.delete(responseId, options), executor);
  }

  public Flowable<ResponseStreamEvent> createStreaming(ResponseCreateParams params) {
    return createStreaming(params, RequestOptions.NONE);
  }

  public Flowable<ResponseStreamEvent> createStreaming(
      ResponseCreateParams params, RequestOptions options) {
    return RxStreams.fromIterable(() -> sync.createStreaming(params, options), executor);
  }

  public InputItemsAsyncService inputItems() {
    return inputItems;
  }
}
