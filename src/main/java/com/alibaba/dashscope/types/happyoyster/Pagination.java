// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.happyoyster;

import com.alibaba.dashscope.types.common.ResponseBase;

/** Page metadata shared by WorldPage/TravelPage; paginate from the response, not the request. */
public final class Pagination extends ResponseBase {
  private Integer page;
  private Integer pageSize;
  private Long total;
  private Boolean hasMore;

  public Integer getPage() {
    return page;
  }

  public Integer getPageSize() {
    return pageSize;
  }

  public Long getTotal() {
    return total;
  }

  public Boolean getHasMore() {
    return hasMore;
  }
}
