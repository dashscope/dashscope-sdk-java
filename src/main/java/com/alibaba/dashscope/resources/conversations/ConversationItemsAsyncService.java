// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.conversations;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.resources.AsyncFutures;
import com.alibaba.dashscope.types.common.CursorListParams;
import com.alibaba.dashscope.types.conversations.AsyncConversationItemList;
import com.alibaba.dashscope.types.conversations.ConversationItem;
import com.alibaba.dashscope.types.conversations.ConversationItemDeleted;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** Async variant of {@link ConversationItemsService}. */
public final class ConversationItemsAsyncService {
  private final ConversationItemsService sync;
  private final Executor executor;

  public ConversationItemsAsyncService(ConversationItemsService sync, Executor executor) {
    this.sync = sync;
    this.executor = executor;
  }

  public CompletableFuture<AsyncConversationItemList> create(
      String conversationId, List<Object> items) {
    return create(conversationId, items, RequestOptions.NONE);
  }

  public CompletableFuture<AsyncConversationItemList> create(
      String conversationId, List<Object> items, RequestOptions options) {
    return AsyncFutures.supplyAsync(
        () -> sync.createAsync(conversationId, items, options), executor);
  }

  public CompletableFuture<AsyncConversationItemList> list(String conversationId) {
    return AsyncFutures.supplyAsync(() -> sync.listAsync(conversationId), executor);
  }

  public CompletableFuture<AsyncConversationItemList> list(
      String conversationId, CursorListParams params) {
    return list(conversationId, params, RequestOptions.NONE);
  }

  public CompletableFuture<AsyncConversationItemList> list(
      String conversationId, CursorListParams params, RequestOptions options) {
    return AsyncFutures.supplyAsync(
        () -> sync.listAsync(conversationId, params, options), executor);
  }

  public CompletableFuture<ConversationItem> get(String conversationId, String itemId) {
    return get(conversationId, itemId, RequestOptions.NONE);
  }

  public CompletableFuture<ConversationItem> get(
      String conversationId, String itemId, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.get(conversationId, itemId, options), executor);
  }

  public CompletableFuture<ConversationItemDeleted> delete(String conversationId, String itemId) {
    return delete(conversationId, itemId, RequestOptions.NONE);
  }

  public CompletableFuture<ConversationItemDeleted> delete(
      String conversationId, String itemId, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.delete(conversationId, itemId, options), executor);
  }
}
