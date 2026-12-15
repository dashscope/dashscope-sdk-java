// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.happyoyster;

import com.alibaba.dashscope.types.common.ResponseBase;
import java.util.List;

/** GET /travels page: items plus response-side pagination. */
public final class TravelPage extends ResponseBase {
  private List<TravelSummary> items;
  private Pagination pagination;

  public List<TravelSummary> getItems() {
    return items;
  }

  public Pagination getPagination() {
    return pagination;
  }
}
