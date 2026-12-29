// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import com.alibaba.dashscope.types.common.ResponseBase;
import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.BiFunction;
import java.util.function.Consumer;

/**
 * One page of an offset-paginated tokenplan list ({@code PageNo}/{@code PageNum} + {@code PageSize}
 * + {@code Total}). Subclasses declare their item list under a resource-specific field ({@code
 * members} / {@code seats} / {@code packages}) and expose it through {@link #getItems()}.
 *
 * <p>Traversal advances from the <em>requested</em> offsets when the resource bound them, not from
 * the parsed echo: a gateway that omits {@code PageNo} leaves every page reading the default of 1,
 * so advancing from the echo would request page 2 forever.
 *
 * @param <T> item type
 * @param <SELF> concrete page type, so {@code nextPage()} keeps the resource-specific class
 */
public abstract class OffsetPage<T, SELF extends OffsetPage<T, SELF>> extends ResponseBase
    implements Iterable<T> {
  @JsonProperty("pageNo")
  private int pageNo = 1;

  @JsonProperty("pageSize")
  private int pageSize = 10;

  // The tokenplan wire reports the total as "Total"; accept the canonical spelling too so a
  // page parsed straight from a normalized body traverses correctly.
  @JsonProperty("totalCount")
  @JsonAlias({"total_count", "total", "Total"})
  private int totalCount = 0;

  @JsonIgnore private BiFunction<Integer, Integer, SELF> fetchNext;
  @JsonIgnore private BiFunction<Integer, Integer, CompletableFuture<SELF>> fetchNextAsync;
  @JsonIgnore private Integer requestedNo;
  @JsonIgnore private Integer requestedSize;

  /** The items on this page; implemented by each concrete list model. */
  public abstract List<T> getItems();

  /**
   * Attach the {@code (pageNo, pageSize) -> page} fetch callback plus the offsets actually
   * requested; returns this. SDK-internal wiring, called by the resource right after parsing.
   */
  @SuppressWarnings("unchecked")
  public SELF bindPagination(
      BiFunction<Integer, Integer, SELF> callback, Integer requestedNo, Integer requestedSize) {
    this.fetchNext = callback;
    this.requestedNo = requestedNo;
    this.requestedSize = requestedSize;
    return (SELF) this;
  }

  /** Async counterpart of {@link #bindPagination}; binds async-only traversal. */
  @SuppressWarnings("unchecked")
  public SELF bindAsyncPagination(
      BiFunction<Integer, Integer, CompletableFuture<SELF>> callback,
      Integer requestedNo,
      Integer requestedSize) {
    this.fetchNextAsync = callback;
    // Async-only: a sync advance of an async-fetched page must refuse, not block a caller thread.
    this.fetchNext = null;
    this.requestedNo = requestedNo;
    this.requestedSize = requestedSize;
    return (SELF) this;
  }

  public int getPageNo() {
    return pageNo;
  }

  public int getPageSize() {
    return pageSize;
  }

  public int getTotalCount() {
    return totalCount;
  }

  private int cursorNo() {
    return requestedNo != null ? requestedNo : pageNo;
  }

  private int cursorSize() {
    return requestedSize != null ? requestedSize : pageSize;
  }

  /**
   * Whether {@code totalCount} implies a page after this one. Offset arithmetic only: it trusts the
   * server's total and does not consult the fetch callback, so it stays meaningful on a page built
   * without one.
   */
  public boolean hasNextPage() {
    return (long) cursorNo() * cursorSize() < totalCount;
  }

  /** Fetch the following page, or null at the end of the list (or when unbound). */
  public SELF nextPage() {
    if (!hasNextPage() || (fetchNext == null && fetchNextAsync == null)) {
      return null;
    }
    if (fetchNext == null) {
      throw new IllegalStateException(TokenPage.ASYNC_TRAVERSAL_HINT);
    }
    return fetchNext.apply(cursorNo() + 1, cursorSize());
  }

  /** Async {@link #nextPage()}; completes with null at the end of the list. */
  public CompletableFuture<SELF> nextPageAsync() {
    if (!hasNextPage() || (fetchNext == null && fetchNextAsync == null)) {
      return CompletableFuture.completedFuture(null);
    }
    if (fetchNextAsync != null) {
      return fetchNextAsync.apply(cursorNo() + 1, cursorSize());
    }
    return CompletableFuture.completedFuture(fetchNext.apply(cursorNo() + 1, cursorSize()));
  }

  /** Iterate this page's items only; use {@link #iterPages()} to cross pages. */
  @Override
  public Iterator<T> iterator() {
    return getItems().iterator();
  }

  /** This page and every following one, advancing via {@link #nextPage()}. */
  public Iterable<SELF> iterPages() {
    if (fetchNext == null && fetchNextAsync != null) {
      throw new IllegalStateException(TokenPage.ASYNC_TRAVERSAL_HINT);
    }
    return () ->
        new Iterator<SELF>() {
          private SELF current = self();

          @Override
          public boolean hasNext() {
            return current != null;
          }

          @Override
          public SELF next() {
            if (current == null) {
              throw new NoSuchElementException();
            }
            SELF out = current;
            current = out.nextPage();
            return out;
          }
        };
  }

  /**
   * Async {@link #iterPages()}: feed this page and every following one to {@code onPage} in order;
   * the returned future completes when the walk ends. Pages are fetched sequentially.
   */
  public CompletableFuture<Void> iterPagesAsync(Consumer<SELF> onPage) {
    CompletableFuture<Void> done = new CompletableFuture<>();
    walkAsync(self(), onPage, done);
    return done;
  }

  @SuppressWarnings("unchecked")
  private SELF self() {
    return (SELF) this;
  }

  private static <T, S extends OffsetPage<T, S>> void walkAsync(
      S page, Consumer<S> onPage, CompletableFuture<Void> done) {
    S current = page;
    while (true) {
      if (current == null) {
        done.complete(null);
        return;
      }
      try {
        onPage.accept(current);
      } catch (RuntimeException e) {
        done.completeExceptionally(e);
        return;
      }
      CompletableFuture<S> next;
      try {
        next = current.nextPageAsync();
      } catch (RuntimeException e) {
        done.completeExceptionally(e);
        return;
      }
      if (!next.isDone()) {
        // Pending fetch: resume on its completion thread instead of growing this stack.
        next.whenComplete(
            (n, error) -> {
              if (error != null) {
                done.completeExceptionally(error);
              } else {
                walkAsync(n, onPage, done);
              }
            });
        return;
      }
      // Already completed (sync-bound page): advance inline without recursing, so a deep
      // list cannot overflow the stack.
      try {
        current = next.join();
      } catch (CompletionException e) {
        done.completeExceptionally(e.getCause() != null ? e.getCause() : e);
        return;
      }
    }
  }
}
