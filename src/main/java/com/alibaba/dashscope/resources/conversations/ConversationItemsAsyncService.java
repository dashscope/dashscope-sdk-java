// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.conversations;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.resources.AsyncFutures;
import com.alibaba.dashscope.types.common.AsyncCursorPage;
import com.alibaba.dashscope.types.common.CursorListParams;
import com.alibaba.dashscope.types.common.CursorPage;
import com.alibaba.dashscope.types.common.ResponseBase;
import com.alibaba.dashscope.types.conversations.AsyncConversationItemList;
import com.alibaba.dashscope.types.conversations.ConversationItem;
import com.alibaba.dashscope.types.conversations.ConversationItemDeleted;
import com.alibaba.dashscope.types.conversations.ConversationItemList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * Async variant of {@link ConversationItemsService}; list pages carry an executor-backed fetcher.
 */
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

  /** items.create wrapped as an async page; cross-page fetches follow the list (GET) contract. */
  public CompletableFuture<AsyncConversationItemList> create(
      String conversationId, List<Object> items, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.create(conversationId, items, options), executor)
        .thenApply(
            list -> toAsync(conversationId, list, CursorListParams.builder().build(), options));
  }

  public CompletableFuture<AsyncConversationItemList> list(String conversationId) {
    return list(conversationId, null, RequestOptions.NONE);
  }

  public CompletableFuture<AsyncConversationItemList> list(
      String conversationId, CursorListParams params) {
    return list(conversationId, params, RequestOptions.NONE);
  }

  public CompletableFuture<AsyncConversationItemList> list(
      String conversationId, CursorListParams params, RequestOptions options) {
    CursorListParams p = params == null ? CursorListParams.builder().build() : params;
    return fetch(conversationId, p, options);
  }

  private CompletableFuture<AsyncConversationItemList> fetch(
      String conversationId, CursorListParams params, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.list(conversationId, params, options), executor)
        .thenApply(list -> toAsync(conversationId, list, params, options));
  }

  private AsyncConversationItemList toAsync(
      String conversationId,
      ConversationItemList list,
      CursorListParams params,
      RequestOptions options) {
    CursorPage<ConversationItem> page = list.getPage();
    AsyncCursorPage<ConversationItem> async =
        new AsyncCursorPage<>(
            page.getData(),
            page.isHasMore(),
            page.getObject(),
            page.getFirstId(),
            page.getLastId(),
            cursor ->
                fetch(conversationId, nextParams(params, cursor), options)
                    .thenApply(AsyncConversationItemList::getPage),
            ConversationItem::getId);
    copyEnvelope(page, async);
    AsyncConversationItemList out =
        new AsyncConversationItemList(
            async, cursor -> fetch(conversationId, nextParams(params, cursor), options));
    copyEnvelope(list, out);
    return out;
  }

  private static CursorListParams nextParams(CursorListParams params, String cursor) {
    return CursorListParams.builder()
        .after(cursor)
        .limit(params.getLimit())
        .order(params.getOrder())
        .build();
  }

  private static void copyEnvelope(ResponseBase from, ResponseBase to) {
    to.fillEnvelope(
        from.getRequestId(),
        from.getStatusCode(),
        from.getCode(),
        from.getMessage(),
        from.getHeaders());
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
