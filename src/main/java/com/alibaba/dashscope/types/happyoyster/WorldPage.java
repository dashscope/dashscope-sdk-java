// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.happyoyster;

import com.alibaba.dashscope.types.common.ResponseBase;
import java.util.List;

/** GET /worlds page: items plus response-side pagination. */
public final class WorldPage extends ResponseBase {
  private List<WorldSummary> items;
  private Pagination pagination;

  public List<WorldSummary> getItems() {
    return items;
  }

  public Pagination getPagination() {
    return pagination;
  }
}
