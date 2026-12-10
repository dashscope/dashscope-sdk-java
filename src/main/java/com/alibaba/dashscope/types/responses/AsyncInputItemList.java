// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.responses;

import com.alibaba.dashscope.types.common.AsyncCursorPage;
import com.alibaba.dashscope.types.common.ResponseBase;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/**
 * Async twin of {@link InputItemList}: wraps an {@link AsyncCursorPage}; cross-page walks compose
 * with thenCompose and never block the calling thread. {@code createdAt} is Unix milliseconds.
 */
public final class AsyncInputItemList extends ResponseBase implements Iterable<InputItem> {
  private final AsyncCursorPage<InputItem> page;
  private final String id;
  private final String model;
  private final Long createdAt;
  private final Function<String, CompletableFuture<AsyncInputItemList>> fetcher;

  public AsyncInputItemList(
      AsyncCursorPage<InputItem> page,
      String id,
      String model,
      Long createdAt,
      Function<String, CompletableFuture<AsyncInputItemList>> fetcher) {
    this.page = page;
    this.id = id;
    this.model = model;
    this.createdAt = createdAt;
    this.fetcher = fetcher;
  }

  public AsyncCursorPage<InputItem> getPage() {
    return page;
  }

  public String getId() {
    return id;
  }

  public String getModel() {
    return model;
  }

  /** Unix milliseconds (unlike StoredResponse timestamps, which are seconds). */
  public Long getCreatedAt() {
    return createdAt;
  }

  public List<InputItem> getData() {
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
  public CompletableFuture<AsyncInputItemList> nextPageAsync() {
    if (!hasNextPage()) {
      CompletableFuture<AsyncInputItemList> failed = new CompletableFuture<>();
      failed.completeExceptionally(new IllegalStateException("no next page"));
      return failed;
    }
    return fetcher.apply(cursor());
  }

  @Override
  public Iterator<InputItem> iterator() {
    return page.iterator();
  }
}
