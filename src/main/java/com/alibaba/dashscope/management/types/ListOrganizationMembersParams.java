// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import java.util.LinkedHashMap;
import java.util.Map;

/** Filters for {@code tokenPlan().members().list} (ListOrganizationMembers); page defaults 1/20. */
public final class ListOrganizationMembersParams {
  private final String name;
  private final String status;
  private final Boolean hasSeat;
  private final Integer pageNum;
  private final Integer pageSize;

  private ListOrganizationMembersParams(Builder builder) {
    this.name = builder.name;
    this.status = builder.status;
    this.hasSeat = builder.hasSeat;
    this.pageNum = builder.pageNum;
    this.pageSize = builder.pageSize;
  }

  public static Builder builder() {
    return new Builder();
  }

  public Builder toBuilder() {
    return builder()
        .name(name)
        .status(status)
        .hasSeat(hasSeat)
        .pageNum(pageNum)
        .pageSize(pageSize);
  }

  public String getName() {
    return name;
  }

  public String getStatus() {
    return status;
  }

  public Boolean getHasSeat() {
    return hasSeat;
  }

  public Integer getPageNum() {
    return pageNum;
  }

  public Integer getPageSize() {
    return pageSize;
  }

  /** Java-name call values for the op registry; nulls are omitted there. SDK-internal. */
  public Map<String, Object> toParamMap() {
    Map<String, Object> values = new LinkedHashMap<>();
    values.put("name", name);
    values.put("status", status);
    values.put("hasSeat", hasSeat);
    values.put("pageNum", pageNum);
    values.put("pageSize", pageSize);
    return values;
  }

  public static final class Builder {
    private String name;
    private String status;
    private Boolean hasSeat;
    private Integer pageNum = 1;
    private Integer pageSize = 20;

    public Builder name(String name) {
      this.name = name;
      return this;
    }

    public Builder status(String status) {
      this.status = status;
      return this;
    }

    public Builder hasSeat(Boolean hasSeat) {
      this.hasSeat = hasSeat;
      return this;
    }

    public Builder pageNum(Integer pageNum) {
      this.pageNum = pageNum;
      return this;
    }

    public Builder pageSize(Integer pageSize) {
      this.pageSize = pageSize;
      return this;
    }

    public ListOrganizationMembersParams build() {
      return new ListOrganizationMembersParams(this);
    }
  }
}