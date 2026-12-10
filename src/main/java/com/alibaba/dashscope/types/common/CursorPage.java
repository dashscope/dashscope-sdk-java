// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.common;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.function.Function;

/**
 * Cursor-paginated list page (spec §3.6): {@code {object, data[], has_more}} with an optional
 * first_id/last_id pair (batch list). The cursor is last_id when present, else the last element's
 * id; the fetcher receives the raw cursor value (query encoding belongs to the transport).
 */
public final class CursorPage<T> extends ResponseBase implements Iterable<T> {
  private final List<T> data;
  private final boolean hasMore;
  private final String object;
  private final String firstId;
  private final String lastId;
  private final transient Function<String, CursorPage<T>> fetcher;
  private final transient Function<T, String> idExtractor;

  public CursorPage(
      List<T> data,
      boolean hasMore,
      String object,
      Function<String, CursorPage<T>> fetcher,
      Function<T, String> idExtractor) {
    this(data, hasMore, object, null, null, fetcher, idExtractor);
  }

  public CursorPage(
      List<T> data,
      boolean hasMore,
      String object,
      String firstId,
      String lastId,
      Function<String, CursorPage<T>> fetcher,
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

  /** Raw cursor for the next page: last_id when present, else the last element's id. */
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

  public CursorPage<T> nextPage() {
    if (!hasNextPage()) {
      throw new IllegalStateException("no next page");
    }
    return fetcher.apply(cursor());
  }

  /** Lazy walk starting at this page, following hasNextPage/nextPage. */
  public Iterable<CursorPage<T>> iterPages() {
    return () ->
        new Iterator<CursorPage<T>>() {
          private CursorPage<T> current = CursorPage.this;

          @Override
          public boolean hasNext() {
            return current != null;
          }

          @Override
          public CursorPage<T> next() {
            if (current == null) {
              throw new NoSuchElementException();
            }
            CursorPage<T> out = current;
            current = current.hasNextPage() ? current.nextPage() : null;
            return out;
          }
        };
  }

  @Override
  public Iterator<T> iterator() {
    return data.iterator();
  }
}
