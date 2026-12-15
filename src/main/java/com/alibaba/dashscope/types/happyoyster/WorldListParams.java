// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.happyoyster;

/** GET /worlds filters; null members are omitted from the query. */
public final class WorldListParams {
  private final Integer page;
  private final Integer pageSize;
  private final String status;

  private WorldListParams(Builder b) {
    this.page = b.page;
    this.pageSize = b.pageSize;
    this.status = b.status;
  }

  public static Builder builder() {
    return new Builder();
  }

  public Integer getPage() {
    return page;
  }

  public Integer getPageSize() {
    return pageSize;
  }

  public String getStatus() {
    return status;
  }

  public static final class Builder {
    private Integer page;
    private Integer pageSize;
    private String status;

    private Builder() {}

    public Builder page(Integer page) {
      this.page = page;
      return this;
    }

    public Builder pageSize(Integer pageSize) {
      this.pageSize = pageSize;
      return this;
    }

    public Builder status(String status) {
      this.status = status;
      return this;
    }

    public WorldListParams build() {
      return new WorldListParams(this);
    }
  }
}
