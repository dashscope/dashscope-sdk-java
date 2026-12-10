// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Filters for {@code tokenPlan().sharedPackages().list} (ListSubscriptionSharedPackages); page
 * defaults 1/20.
 */
public final class ListSubscriptionSharedPackagesParams {
  private final Integer pageNo;
  private final Integer pageSize;
  private final List<String> statusList;

  private ListSubscriptionSharedPackagesParams(Builder builder) {
    this.pageNo = builder.pageNo;
    this.pageSize = builder.pageSize;
    this.statusList = builder.statusList;
  }

  public static Builder builder() {
    return new Builder();
  }

  public Builder toBuilder() {
    return builder().pageNo(pageNo).pageSize(pageSize).statusList(statusList);
  }

  public Integer getPageNo() {
    return pageNo;
  }

  public Integer getPageSize() {
    return pageSize;
  }

  public List<String> getStatusList() {
    return statusList;
  }

  /** Java-name call values for the op registry; nulls are omitted there. SDK-internal. */
  public Map<String, Object> toParamMap() {
    Map<String, Object> values = new LinkedHashMap<>();
    values.put("pageNo", pageNo);
    values.put("pageSize", pageSize);
    values.put("statusList", statusList);
    return values;
  }

  public static final class Builder {
    private Integer pageNo = 1;
    private Integer pageSize = 20;
    private List<String> statusList;

    public Builder pageNo(Integer pageNo) {
      this.pageNo = pageNo;
      return this;
    }

    public Builder pageSize(Integer pageSize) {
      this.pageSize = pageSize;
      return this;
    }

    public Builder statusList(List<String> statusList) {
      this.statusList = statusList;
      return this;
    }

    public ListSubscriptionSharedPackagesParams build() {
      return new ListSubscriptionSharedPackagesParams(this);
    }
  }
}
