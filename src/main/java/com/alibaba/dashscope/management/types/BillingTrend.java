// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import com.alibaba.dashscope.types.common.ResponseBase;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.List;

/** Billing trend across time buckets, optionally grouped. */
public final class BillingTrend extends ResponseBase {
  @JsonProperty("costTotals")
  private CostTotals costTotals;

  @JsonProperty("groupByTotal")
  private List<GroupByTotal> groupByTotal = new ArrayList<>();

  @JsonProperty("resultByTime")
  private List<ResultByTime> resultByTime = new ArrayList<>();

  @JsonProperty("historyPeriod")
  private Object historyPeriod;

  private BillingTrend() {}

  public CostTotals getCostTotals() {
    return costTotals;
  }

  public List<GroupByTotal> getGroupByTotal() {
    return groupByTotal;
  }

  public List<ResultByTime> getResultByTime() {
    return resultByTime;
  }

  public Object getHistoryPeriod() {
    return historyPeriod;
  }
}
