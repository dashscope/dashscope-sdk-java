// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Filters for {@code tokenPlan().seats().list} (GetSubscriptionSeatDetails); page defaults 1/20.
 */
public final class GetSubscriptionSeatDetailsParams {
  private final Integer pageNo;
  private final Integer pageSize;
  private final List<String> statusList;
  private final String seatId;
  private final String seatType;
  private final Boolean queryAssigned;

  private GetSubscriptionSeatDetailsParams(Builder builder) {
    this.pageNo = builder.pageNo;
    this.pageSize = builder.pageSize;
    this.statusList = builder.statusList;
    this.seatId = builder.seatId;
    this.seatType = builder.seatType;
    this.queryAssigned = builder.queryAssigned;
  }

  public static Builder builder() {
    return new Builder();
  }

  public Builder toBuilder() {
    return builder()
        .pageNo(pageNo)
        .pageSize(pageSize)
        .statusList(statusList)
        .seatId(seatId)
        .seatType(seatType)
        .queryAssigned(queryAssigned);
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

  public String getSeatId() {
    return seatId;
  }

  public String getSeatType() {
    return seatType;
  }

  public Boolean getQueryAssigned() {
    return queryAssigned;
  }

  /** Java-name call values for the op registry; nulls are omitted there. SDK-internal. */
  public Map<String, Object> toParamMap() {
    Map<String, Object> values = new LinkedHashMap<>();
    values.put("pageNo", pageNo);
    values.put("pageSize", pageSize);
    values.put("statusList", statusList);
    values.put("seatId", seatId);
    values.put("seatType", seatType);
    values.put("queryAssigned", queryAssigned);
    return values;
  }

  public static final class Builder {
    private Integer pageNo = 1;
    private Integer pageSize = 20;
    private List<String> statusList;
    private String seatId;
    private String seatType;
    private Boolean queryAssigned;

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

    public Builder seatId(String seatId) {
      this.seatId = seatId;
      return this;
    }

    public Builder seatType(String seatType) {
      this.seatType = seatType;
      return this;
    }

    public Builder queryAssigned(Boolean queryAssigned) {
      this.queryAssigned = queryAssigned;
      return this;
    }

    public GetSubscriptionSeatDetailsParams build() {
      return new GetSubscriptionSeatDetailsParams(this);
    }
  }
}
