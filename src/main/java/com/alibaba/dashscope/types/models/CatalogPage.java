// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.models;

import com.alibaba.dashscope.types.common.ResponseBase;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.BiFunction;
import java.util.function.Consumer;

/**
 * One page of an offset-paginated catalog list ({@code page_no} + {@code page_size} + {@code
 * total}). Subclasses declare their item list under a resource-specific field ({@code models} /
 * {@code quotas} / {@code permissions}) and expose it through {@link #getItems()}.
 *
 * <p>Traversal advances from the <em>requested</em> offsets when the resource bound them, not from
 * the parsed echo: a gateway that omits {@code page_no} leaves every page reading the default of 1,
 * so advancing from the echo would request page 2 forever.
 *
 * <p>When the wire omits {@code total}, the resource marks the page {@link #markTotalUnknown()}:
 * {@code totalCount} then falls back to the item count for display, and traversal continues while
 * pages come back full instead of stopping at the first page.
 *
 * @param <T> item type
 * @param <SELF> concrete page type, so {@code nextPage()} keeps the resource-specific class
 */
public abstract class CatalogPage<T, SELF extends CatalogPage<T, SELF>> extends ResponseBase
    implements Iterable<T> {
  public static final String ASYNC_TRAVERSAL_HINT =
      "this page was fetched through DashScopeAsyncClient, so advancing it is asynchronous; "
          + "use nextPageAsync() or iterPagesAsync() instead of the synchronous traversal";

  private final int pageNo;
  private final int pageSize;
  private final int totalCount;

  private boolean totalUnknown;
  private boolean terminal;
  private BiFunction<Integer, Integer, SELF> fetchNext;
  private BiFunction<Integer, Integer, CompletableFuture<SELF>> fetchNextAsync;
  private Integer requestedNo;
  private Integer requestedSize;

  protected CatalogPage(int pageNo, int pageSize, int totalCount) {
    this.pageNo = pageNo;
    this.pageSize = pageSize;
    this.totalCount = totalCount;
  }

  /** The items on this page; implemented by each concrete list model. */
  public abstract List<T> getItems();

  /**
   * Mark the wire total as absent: {@code totalCount} is the item-count fallback for display only,
   * and {@link #hasNextPage()} switches to full-page continuation. SDK-internal wiring; returns
   * this.
   */
  @SuppressWarnings("unchecked")
  public SELF markTotalUnknown() {
    this.totalUnknown = true;
    return (SELF) this;
  }

  public boolean isTotalUnknown() {
    return totalUnknown;
  }

  /**
   * Mark this page as the whole list (bare-array wire shape): no page follows regardless of the
   * bound offsets, so traversal cannot fabricate pages or duplicate items. SDK-internal wiring;
   * returns this.
   */
  @SuppressWarnings("unchecked")
  public SELF markTerminal() {
    this.terminal = true;
    return (SELF) this;
  }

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
   * Whether a page follows this one. With a known total it is offset arithmetic only (it trusts the
   * server's total and stays meaningful on a page built without a fetch callback); with an unknown
   * total a full page implies continuation.
   */
  public boolean hasNextPage() {
    if (terminal) {
      return false;
    }
    if (totalUnknown) {
      return getItems().size() >= cursorSize();
    }
    return (long) cursorNo() * cursorSize() < totalCount;
  }

  /** Fetch the following page, or null at the end of the list (or when unbound). */
  public SELF nextPage() {
    if (!hasNextPage() || (fetchNext == null && fetchNextAsync == null)) {
      return null;
    }
    if (fetchNext == null) {
      throw new IllegalStateException(ASYNC_TRAVERSAL_HINT);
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
      throw new IllegalStateException(ASYNC_TRAVERSAL_HINT);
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

  private static <T, S extends CatalogPage<T, S>> void walkAsync(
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
      // catalog cannot overflow the stack.
      try {
        current = next.join();
      } catch (CompletionException e) {
        done.completeExceptionally(e.getCause() != null ? e.getCause() : e);
        return;
      }
    }
  }
}
