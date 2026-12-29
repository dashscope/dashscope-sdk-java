// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.conversations;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.resources.AsyncFutures;
import com.alibaba.dashscope.types.conversations.Conversation;
import com.alibaba.dashscope.types.conversations.ConversationCreateParams;
import com.alibaba.dashscope.types.conversations.ConversationDeleted;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** Async variant of {@link ConversationsService}. */
public final class ConversationsAsyncService {
  private final ConversationsService sync;
  private final Executor executor;
  private final ConversationItemsAsyncService items;

  public ConversationsAsyncService(ConversationsService sync, Executor executor) {
    this.sync = sync;
    this.executor = executor;
    this.items = new ConversationItemsAsyncService(sync.items(), executor);
  }

  public CompletableFuture<Conversation> create(ConversationCreateParams params) {
    return create(params, RequestOptions.NONE);
  }

  public CompletableFuture<Conversation> create(
      ConversationCreateParams params, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.create(params, options), executor);
  }

  public CompletableFuture<Conversation> get(String conversationId) {
    return get(conversationId, RequestOptions.NONE);
  }

  public CompletableFuture<Conversation> get(String conversationId, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.get(conversationId, options), executor);
  }

  public CompletableFuture<Conversation> update(
      String conversationId, Map<String, String> metadata) {
    return update(conversationId, metadata, RequestOptions.NONE);
  }

  public CompletableFuture<Conversation> update(
      String conversationId, Map<String, String> metadata, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.update(conversationId, metadata, options), executor);
  }

  public CompletableFuture<ConversationDeleted> delete(String conversationId) {
    return delete(conversationId, RequestOptions.NONE);
  }

  public CompletableFuture<ConversationDeleted> delete(
      String conversationId, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.delete(conversationId, options), executor);
  }

  public ConversationItemsAsyncService items() {
    return items;
  }
}
