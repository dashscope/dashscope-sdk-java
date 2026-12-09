// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class CursorPageTest {
  private static final Function<String, String> ID = s -> s;

  @Test
  void cursorPrefersLastIdThenLastElement() {
    CursorPage<String> withLastId =
        new CursorPage<>(Arrays.asList("a", "b"), true, "list", "first", "last", c -> null, ID);
    assertEquals("last", withLastId.cursor());
    CursorPage<String> noLastId =
        new CursorPage<>(Arrays.asList("a", "b"), true, "list", c -> null, ID);
    assertEquals("b", noLastId.cursor());
    CursorPage<String> empty = new CursorPage<>(new ArrayList<>(), true, "list", c -> null, ID);
    assertFalse(empty.hasNextPage());
  }

  @Test
  void nextPageFollowsFetcherAndIterPagesWalksLazily() {
    CursorPage<String> page2 = new CursorPage<>(Arrays.asList("c"), false, "list", c -> null, ID);
    CursorPage<String> page1 =
        new CursorPage<>(
            Arrays.asList("a", "b"),
            true,
            "list",
            c -> {
              assertEquals("b", c);
              return page2;
            },
            ID);
    assertTrue(page1.hasNextPage());
    List<String> seen = new ArrayList<>();
    for (CursorPage<String> p : page1.iterPages()) {
      for (String s : p) {
        seen.add(s);
      }
    }
    assertEquals(Arrays.asList("a", "b", "c"), seen);
    assertFalse(page2.hasNextPage());
    assertThrows(IllegalStateException.class, page2::nextPage);
  }

  @Test
  void asyncNextPageChains() throws Exception {
    AsyncCursorPage<String> page2 =
        new AsyncCursorPage<>(Arrays.asList("c"), false, "list", c -> null, ID);
    AsyncCursorPage<String> page1 =
        new AsyncCursorPage<>(
            Arrays.asList("a"), true, "list", c -> CompletableFuture.completedFuture(page2), ID);
    AsyncCursorPage<String> next = page1.nextPageAsync().get();
    assertEquals(Arrays.asList("c"), next.getData());
    CompletableFuture<AsyncCursorPage<String>> none = page2.nextPageAsync();
    assertTrue(none.isCompletedExceptionally());
    try {
      none.get();
    } catch (ExecutionException e) {
      assertTrue(e.getCause() instanceof IllegalStateException);
    }
  }
}
