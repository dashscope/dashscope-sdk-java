// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.alibaba.dashscope.transport.JsonSupport;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/**
 * Async-walk contract of the management page types, mirroring CatalogPageTest: sync-bound pages
 * advance through already-completed futures, so the walk must loop (trampoline), not recurse, and
 * any fetch failure must fail the returned future instead of hanging or throwing synchronously.
 */
class ManagementPageWalkTest {

  private static OrgMemberPage offsetPage(int no, int size, int total) throws Exception {
    return JsonSupport.mapper()
        .readValue(
            "{\"pageNo\":"
                + no
                + ",\"pageSize\":"
                + size
                + ",\"totalCount\":"
                + total
                + ",\"members\":[]}",
            OrgMemberPage.class);
  }

  @SuppressWarnings("unchecked")
  private static TokenPage<Object> tokenPage(int no, int total) throws Exception {
    String nextToken = no < total ? "\"nextToken\":\"t" + (no + 1) + "\"," : "";
    return JsonSupport.mapper()
        .readValue("{\"items\":[]," + nextToken + "\"totalCount\":" + total + "}", TokenPage.class);
  }

  @Test
  void offsetAsyncWalkOfSyncBoundPagesDoesNotGrowStack() throws Exception {
    int total = 20_000;
    @SuppressWarnings("unchecked")
    BiFunction<Integer, Integer, OrgMemberPage>[] fetch = new BiFunction[1];
    fetch[0] =
        (no, size) -> {
          try {
            return no <= total
                ? offsetPage(no, size, total).bindPagination(fetch[0], no, size)
                : null;
          } catch (Exception e) {
            throw new RuntimeException(e);
          }
        };
    OrgMemberPage first = offsetPage(1, 1, total).bindPagination(fetch[0], 1, 1);
    AtomicInteger seen = new AtomicInteger();
    first.iterPagesAsync(p -> seen.incrementAndGet()).get(10, TimeUnit.SECONDS);
    assertEquals(total, seen.get());
  }

  @Test
  void offsetAsyncWalkFailsFutureWhenMidWalkFetchThrows() throws Exception {
    // Pages 1-2 fetch fine; advancing past page 2 throws inside the walk. The returned future
    // must fail with that cause, not hang forever.
    @SuppressWarnings("unchecked")
    BiFunction<Integer, Integer, OrgMemberPage>[] fetch = new BiFunction[1];
    fetch[0] =
        (no, size) -> {
          if (no == 3) {
            throw new IllegalStateException("page-3 boom");
          }
          try {
            return offsetPage(no, size, 5).bindPagination(fetch[0], no, size);
          } catch (Exception e) {
            throw new RuntimeException(e);
          }
        };
    OrgMemberPage first = offsetPage(1, 1, 5).bindPagination(fetch[0], 1, 1);
    AtomicInteger seen = new AtomicInteger();
    CompletableFuture<Void> done = first.iterPagesAsync(p -> seen.incrementAndGet());
    ExecutionException error =
        assertThrows(ExecutionException.class, () -> done.get(5, TimeUnit.SECONDS));
    assertEquals("page-3 boom", error.getCause().getMessage());
    assertEquals(2, seen.get());
  }

  @Test
  void offsetAsyncWalkFirstFetchErrorFailsFutureNotSyncThrow() throws Exception {
    // The very first advance throws: iterPagesAsync must still return a failed future, per its
    // javadoc contract, instead of letting the exception escape synchronously.
    @SuppressWarnings("unchecked")
    BiFunction<Integer, Integer, OrgMemberPage>[] fetch = new BiFunction[1];
    fetch[0] =
        (no, size) -> {
          throw new IllegalStateException("page-2 boom");
        };
    OrgMemberPage first = offsetPage(1, 1, 5).bindPagination(fetch[0], 1, 1);
    CompletableFuture<Void> done = first.iterPagesAsync(p -> {});
    ExecutionException error =
        assertThrows(ExecutionException.class, () -> done.get(5, TimeUnit.SECONDS));
    assertEquals("page-2 boom", error.getCause().getMessage());
  }

  @Test
  void tokenAsyncWalkOfSyncBoundPagesDoesNotGrowStack() throws Exception {
    int total = 20_000;
    @SuppressWarnings("unchecked")
    Function<String, TokenPage<Object>>[] fetch = new Function[1];
    fetch[0] =
        token -> {
          try {
            int no = Integer.parseInt(token.substring(1));
            return no <= total ? tokenPage(no, total).bindPagination(fetch[0]) : null;
          } catch (Exception e) {
            throw new RuntimeException(e);
          }
        };
    TokenPage<Object> first = tokenPage(1, total).bindPagination(fetch[0]);
    AtomicInteger seen = new AtomicInteger();
    first.iterPagesAsync(p -> seen.incrementAndGet()).get(10, TimeUnit.SECONDS);
    assertEquals(total, seen.get());
  }

  @Test
  void tokenAsyncWalkFailsFutureWhenMidWalkFetchThrows() throws Exception {
    @SuppressWarnings("unchecked")
    Function<String, TokenPage<Object>>[] fetch = new Function[1];
    fetch[0] =
        token -> {
          if ("t3".equals(token)) {
            throw new IllegalStateException("token-3 boom");
          }
          try {
            int no = Integer.parseInt(token.substring(1));
            return tokenPage(no, 5).bindPagination(fetch[0]);
          } catch (Exception e) {
            throw new RuntimeException(e);
          }
        };
    TokenPage<Object> first = tokenPage(1, 5).bindPagination(fetch[0]);
    AtomicInteger seen = new AtomicInteger();
    CompletableFuture<Void> done = first.iterPagesAsync(p -> seen.incrementAndGet());
    ExecutionException error =
        assertThrows(ExecutionException.class, () -> done.get(5, TimeUnit.SECONDS));
    assertEquals("token-3 boom", error.getCause().getMessage());
    assertEquals(2, seen.get());
  }
}
