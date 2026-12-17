// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.responses;

import com.alibaba.dashscope.types.common.CursorPage;
import com.alibaba.dashscope.types.common.ResponseBase;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.function.Function;

/**
 * One cursor page of {@code input_items}. {@code id} is the parent response id, {@code model} the
 * model that produced it, {@code createdAt} Unix <b>milliseconds</b> (the response object uses
 * seconds). Cursor prefers last_id, else the last element's id.
 */
public final class InputItemList extends ResponseBase implements Iterable<InputItem> {
  private final CursorPage<InputItem> page;
  private final String id;
  private final String model;
  private final Long createdAt;
  private final Function<String, InputItemList> fetcher;

  public InputItemList(
      CursorPage<InputItem> page,
      String id,
      String model,
      Long createdAt,
      Function<String, InputItemList> fetcher) {
    this.page = page;
    this.id = id;
    this.model = model;
    this.createdAt = createdAt;
    this.fetcher = fetcher;
  }

  public CursorPage<InputItem> getPage() {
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

  public InputItemList nextPage() {
    if (!hasNextPage()) {
      throw new IllegalStateException("no next page");
    }
    return fetcher.apply(cursor());
  }

  /** Lazy walk starting at this page, following hasNextPage/nextPage. */
  public Iterable<InputItemList> iterPages() {
    return () ->
        new Iterator<InputItemList>() {
          private InputItemList current = InputItemList.this;

          @Override
          public boolean hasNext() {
            return current != null;
          }

          @Override
          public InputItemList next() {
            if (current == null) {
              throw new NoSuchElementException();
            }
            InputItemList out = current;
            current = current.hasNextPage() ? current.nextPage() : null;
            return out;
          }
        };
  }

  @Override
  public Iterator<InputItem> iterator() {
    return page.iterator();
  }
}
