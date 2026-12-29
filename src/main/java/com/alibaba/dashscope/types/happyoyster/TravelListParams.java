// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.happyoyster;

/** GET /travels filters; null members are omitted from the query. */
public final class TravelListParams {
  private final Integer page;
  private final Integer pageSize;
  private final String status;
  private final String encryptedWorldId;

  private TravelListParams(Builder b) {
    this.page = b.page;
    this.pageSize = b.pageSize;
    this.status = b.status;
    this.encryptedWorldId = b.encryptedWorldId;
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

  public String getEncryptedWorldId() {
    return encryptedWorldId;
  }

  public static final class Builder {
    private Integer page;
    private Integer pageSize;
    private String status;
    private String encryptedWorldId;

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

    public Builder encryptedWorldId(String encryptedWorldId) {
      this.encryptedWorldId = encryptedWorldId;
      return this;
    }

    public TravelListParams build() {
      return new TravelListParams(this);
    }
  }
}
