// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import com.alibaba.dashscope.types.common.ResponseBase;
import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * One page of a {@code nextToken}-paginated modelstudio list (design §4.3). The modelstudio lists
 * answer with {@code nextToken} / {@code maxResults} / {@code totalCount} rather than the offset
 * pagination the tokenplan ops use, so they cannot ride {@link OffsetPage}; the traversal contract
 * is identical — iterating the page walks its items, {@link #iterPages()} crosses pages.
 *
 * <p>One class serves both clients: the resource injects a matching fetch callback after parsing
 * (SDK-internal wiring, like {@code fillEnvelope}). A page fetched through {@code
 * ManagementAsyncClient} binds only the async callback; the synchronous traversal then refuses with
 * a hint instead of blocking a caller thread.
 */
public final class TokenPage<T> extends ResponseBase implements Iterable<T> {
  static final String ASYNC_TRAVERSAL_HINT =
      "this page was fetched through ManagementAsyncClient, so advancing it is asynchronous; "
          + "use nextPageAsync() or iterPagesAsync() instead of the synchronous traversal";

  @JsonProperty("items")
  private List<T> items = new ArrayList<>();

  @JsonProperty("nextToken")
  @JsonAlias("next_token")
  private String nextToken;

  @JsonProperty("maxResults")
  @JsonAlias("max_results")
  private Integer maxResults;

  @JsonProperty("totalCount")
  @JsonAlias("total_count")
  private Integer totalCount;

  @JsonIgnore private Function<String, TokenPage<T>> fetchNext;
  @JsonIgnore private Function<String, CompletableFuture<TokenPage<T>>> fetchNextAsync;

  private TokenPage() {}

  /** Attach the {@code (nextToken) -> page} fetch callback; returns this. SDK-internal wiring. */
  public TokenPage<T> bindPagination(Function<String, TokenPage<T>> callback) {
    this.fetchNext = callback;
    return this;
  }

  /** Async counterpart of {@link #bindPagination}; binds async-only traversal. */
  public TokenPage<T> bindAsyncPagination(
      Function<String, CompletableFuture<TokenPage<T>>> callback) {
    this.fetchNextAsync = callback;
    // Async-only: a sync advance of an async-fetched page must refuse, not block a caller thread.
    this.fetchNext = null;
    return this;
  }

  public List<T> getItems() {
    return items;
  }

  public String getNextToken() {
    return nextToken;
  }

  public Integer getMaxResults() {
    return maxResults;
  }

  public Integer getTotalCount() {
    return totalCount;
  }

  /** Whether a {@code nextToken} and a fetch callback are both present. */
  public boolean hasNextPage() {
    return nextToken != null
        && !nextToken.isEmpty()
        && (fetchNext != null || fetchNextAsync != null);
  }

  /** Fetch the following page, or null at the end of the list (or when unbound). */
  public TokenPage<T> nextPage() {
    if (!hasNextPage()) {
      return null;
    }
    if (fetchNext == null) {
      throw new IllegalStateException(ASYNC_TRAVERSAL_HINT);
    }
    return fetchNext.apply(nextToken);
  }

  /** Async {@link #nextPage()}; completes with null at the end of the list. */
  public CompletableFuture<TokenPage<T>> nextPageAsync() {
    if (!hasNextPage()) {
      return CompletableFuture.completedFuture(null);
    }
    if (fetchNextAsync != null) {
      return fetchNextAsync.apply(nextToken);
    }
    // A sync-bound page advanced asynchronously runs the fetch on the calling thread.
    return CompletableFuture.completedFuture(fetchNext.apply(nextToken));
  }

  /** Iterate this page's items only; use {@link #iterPages()} to cross pages. */
  @Override
  public Iterator<T> iterator() {
    return items.iterator();
  }

  /** This page and every following one, advancing via {@link #nextPage()}. */
  public Iterable<TokenPage<T>> iterPages() {
    if (fetchNext == null && fetchNextAsync != null) {
      throw new IllegalStateException(ASYNC_TRAVERSAL_HINT);
    }
    return () ->
        new Iterator<TokenPage<T>>() {
          private TokenPage<T> current = TokenPage.this;

          @Override
          public boolean hasNext() {
            return current != null;
          }

          @Override
          public TokenPage<T> next() {
            if (current == null) {
              throw new NoSuchElementException();
            }
            TokenPage<T> out = current;
            current = out.nextPage();
            return out;
          }
        };
  }

  /**
   * Async {@link #iterPages()}: feed this page and every following one to {@code onPage} in order;
   * the returned future completes when the walk ends (or fails on a fetch/consumer error). Pages
   * are fetched sequentially — never concurrently.
   */
  public CompletableFuture<Void> iterPagesAsync(Consumer<TokenPage<T>> onPage) {
    CompletableFuture<Void> done = new CompletableFuture<>();
    walkAsync(this, onPage, done);
    return done;
  }

  private static <T> void walkAsync(
      TokenPage<T> page, Consumer<TokenPage<T>> onPage, CompletableFuture<Void> done) {
    TokenPage<T> current = page;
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
      CompletableFuture<TokenPage<T>> next;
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
