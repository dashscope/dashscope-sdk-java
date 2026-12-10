// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.messages;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.resources.AsyncFutures;
import com.alibaba.dashscope.resources.RxStreams;
import com.alibaba.dashscope.types.messages.AnthropicMessage;
import com.alibaba.dashscope.types.messages.AnthropicStreamEvent;
import com.alibaba.dashscope.types.messages.MessageCreateParams;
import io.reactivex.Flowable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** Async variant of {@link MessagesService}. */
public final class MessagesAsyncService {
  private final MessagesService sync;
  private final Executor executor;

  public MessagesAsyncService(MessagesService sync, Executor executor) {
    this.sync = sync;
    this.executor = executor;
  }

  public CompletableFuture<AnthropicMessage> create(MessageCreateParams params) {
    return create(params, RequestOptions.NONE);
  }

  public CompletableFuture<AnthropicMessage> create(
      MessageCreateParams params, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.create(params, options), executor);
  }

  public Flowable<AnthropicStreamEvent> createStreaming(MessageCreateParams params) {
    return createStreaming(params, RequestOptions.NONE);
  }

  public Flowable<AnthropicStreamEvent> createStreaming(
      MessageCreateParams params, RequestOptions options) {
    return RxStreams.fromIterable(() -> sync.createStreaming(params, options), executor);
  }
}
