// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.common;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/**
 * Async twin of {@link CursorPage} (spec §3.6): the fetcher returns a CompletableFuture; cross-page
 * walks compose with thenCompose and never block the calling thread.
 */
public final class AsyncCursorPage<T> extends ResponseBase implements Iterable<T> {
  private final List<T> data;
  private final boolean hasMore;
  private final String object;
  private final String firstId;
  private final String lastId;
  private final transient Function<String, CompletableFuture<AsyncCursorPage<T>>> fetcher;
  private final transient Function<T, String> idExtractor;

  public AsyncCursorPage(
      List<T> data,
      boolean hasMore,
      String object,
      Function<String, CompletableFuture<AsyncCursorPage<T>>> fetcher,
      Function<T, String> idExtractor) {
    this(data, hasMore, object, null, null, fetcher, idExtractor);
  }

  public AsyncCursorPage(
      List<T> data,
      boolean hasMore,
      String object,
      String firstId,
      String lastId,
      Function<String, CompletableFuture<AsyncCursorPage<T>>> fetcher,
      Function<T, String> idExtractor) {
    this.data =
        data == null
            ? Collections.emptyList()
            : Collections.unmodifiableList(new ArrayList<>(data));
    this.hasMore = hasMore;
    this.object = object;
    this.firstId = firstId;
    this.lastId = lastId;
    this.fetcher = fetcher;
    this.idExtractor = idExtractor;
  }

  public List<T> getData() {
    return data;
  }

  public boolean isHasMore() {
    return hasMore;
  }

  public String getObject() {
    return object;
  }

  public String getFirstId() {
    return firstId;
  }

  public String getLastId() {
    return lastId;
  }

  public String cursor() {
    if (lastId != null && !lastId.isEmpty()) {
      return lastId;
    }
    if (data.isEmpty()) {
      return null;
    }
    return idExtractor.apply(data.get(data.size() - 1));
  }

  public boolean hasNextPage() {
    String cursor = cursor();
    return hasMore && cursor != null && !cursor.isEmpty();
  }

  /** No next page fails the future with IllegalStateException instead of throwing synchronously. */
  public CompletableFuture<AsyncCursorPage<T>> nextPageAsync() {
    if (!hasNextPage()) {
      CompletableFuture<AsyncCursorPage<T>> failed = new CompletableFuture<>();
      failed.completeExceptionally(new IllegalStateException("no next page"));
      return failed;
    }
    return fetcher.apply(cursor());
  }

  @Override
  public Iterator<T> iterator() {
    return data.iterator();
  }
}
