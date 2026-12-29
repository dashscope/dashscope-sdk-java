// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.conversations;

import com.alibaba.dashscope.types.common.AsyncCursorPage;
import com.alibaba.dashscope.types.common.ResponseBase;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/**
 * Async twin of {@link ConversationItemList}: wraps an {@link AsyncCursorPage}; cross-page walks
 * compose with thenCompose and never block the calling thread.
 */
public final class AsyncConversationItemList extends ResponseBase
    implements Iterable<ConversationItem> {
  private final AsyncCursorPage<ConversationItem> page;
  private final Function<String, CompletableFuture<AsyncConversationItemList>> fetcher;

  public AsyncConversationItemList(
      AsyncCursorPage<ConversationItem> page,
      Function<String, CompletableFuture<AsyncConversationItemList>> fetcher) {
    this.page = page;
    this.fetcher = fetcher;
  }

  public AsyncCursorPage<ConversationItem> getPage() {
    return page;
  }

  public List<ConversationItem> getData() {
    return page.getData();
  }

  public boolean isHasMore() {
    return page.isHasMore();
  }

  public String getObject() {
    return page.getObject();
  }

  public String getFirstId() {
    return page.getFirstId();
  }

  public String getLastId() {
    return page.getLastId();
  }

  public String cursor() {
    return page.cursor();
  }

  public boolean hasNextPage() {
    return page.hasNextPage();
  }

  /** No next page fails the future with IllegalStateException instead of throwing synchronously. */
  public CompletableFuture<AsyncConversationItemList> nextPageAsync() {
    if (!hasNextPage()) {
      CompletableFuture<AsyncConversationItemList> failed = new CompletableFuture<>();
      failed.completeExceptionally(new IllegalStateException("no next page"));
      return failed;
    }
    return fetcher.apply(cursor());
  }

  @Override
  public Iterator<ConversationItem> iterator() {
    return page.iterator();
  }
}
