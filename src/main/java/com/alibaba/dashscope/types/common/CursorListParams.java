// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.common;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Shared cursor-list query params (spec §2.4/§3.2): after cursor (raw id — query encoding belongs
 * to the transport), limit 1..100, order asc/desc. Unset fields are omitted so server defaults
 * (limit 20, order desc) apply.
 */
public final class CursorListParams {
  private final String after;
  private final Integer limit;
  private final String order;

  private CursorListParams(Builder b) {
    this.after = b.after;
    this.limit = b.limit;
    this.order = b.order;
  }

  public static Builder builder() {
    return new Builder();
  }

  public String getAfter() {
    return after;
  }

  public Integer getLimit() {
    return limit;
  }

  public String getOrder() {
    return order;
  }

  public void validate() {
    if (limit != null && (limit < 1 || limit > 100)) {
      throw new IllegalArgumentException("limit must be between 1 and 100");
    }
    if (order != null && !order.equals("asc") && !order.equals("desc")) {
      throw new IllegalArgumentException("order must be 'asc' or 'desc'");
    }
  }

  public Map<String, String> toQuery() {
    Map<String, String> query = new LinkedHashMap<>();
    if (after != null) {
      query.put("after", after);
    }
    if (limit != null) {
      query.put("limit", String.valueOf(limit));
    }
    if (order != null) {
      query.put("order", order);
    }
    return query;
  }

  public static final class Builder {
    private String after;
    private Integer limit;
    private String order;

    public Builder after(String after) {
      this.after = after;
      return this;
    }

    public Builder limit(Integer limit) {
      this.limit = limit;
      return this;
    }

    public Builder order(String order) {
      this.order = order;
      return this;
    }

    public CursorListParams build() {
      return new CursorListParams(this);
    }
  }
}
