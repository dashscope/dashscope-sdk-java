// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.conversations;

import com.alibaba.dashscope.types.common.CursorPage;
import com.alibaba.dashscope.types.common.ResponseBase;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.function.Function;

/**
 * One cursor page of conversation items (also the items.create result). Cursor prefers last_id,
 * else the last element's id.
 */
public final class ConversationItemList extends ResponseBase implements Iterable<ConversationItem> {
  private final CursorPage<ConversationItem> page;
  private final Function<String, ConversationItemList> fetcher;

  public ConversationItemList(
      CursorPage<ConversationItem> page, Function<String, ConversationItemList> fetcher) {
    this.page = page;
    this.fetcher = fetcher;
  }

  public CursorPage<ConversationItem> getPage() {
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

  public ConversationItemList nextPage() {
    if (!hasNextPage()) {
      throw new IllegalStateException("no next page");
    }
    return fetcher.apply(cursor());
  }

  /** Lazy walk starting at this page, following hasNextPage/nextPage. */
  public Iterable<ConversationItemList> iterPages() {
    return () ->
        new Iterator<ConversationItemList>() {
          private ConversationItemList current = ConversationItemList.this;

          @Override
          public boolean hasNext() {
            return current != null;
          }

          @Override
          public ConversationItemList next() {
            if (current == null) {
              throw new NoSuchElementException();
            }
            ConversationItemList out = current;
            current = current.hasNextPage() ? current.nextPage() : null;
            return out;
          }
        };
  }

  @Override
  public Iterator<ConversationItem> iterator() {
    return page.iterator();
  }
}
