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

  /** Aggregate cost totals of a billing trend. */
  public static final class CostTotals {
    @JsonProperty("amount")
    private String amount;

    @JsonProperty("pretaxAmount")
    private String pretaxAmount;

    @JsonProperty("taxAmount")
    private String taxAmount;

    @JsonProperty("currency")
    private String currency;

    private CostTotals() {}

    public String getAmount() {
      return amount;
    }

    public String getPretaxAmount() {
      return pretaxAmount;
    }

    public String getTaxAmount() {
      return taxAmount;
    }

    public String getCurrency() {
      return currency;
    }
  }

  /** One group-by total row of a billing trend. */
  public static final class GroupByTotal {
    @JsonProperty("key")
    private String key;

    @JsonProperty("name")
    private String name;

    @JsonProperty("amount")
    private String amount;

    @JsonProperty("pretaxAmount")
    private String pretaxAmount;

    @JsonProperty("taxAmount")
    private String taxAmount;

    private GroupByTotal() {}

    public String getKey() {
      return key;
    }

    public String getName() {
      return name;
    }

    public String getAmount() {
      return amount;
    }

    public String getPretaxAmount() {
      return pretaxAmount;
    }

    public String getTaxAmount() {
      return taxAmount;
    }
  }

  /** One time bucket of a billing trend; total/details shapes vary by granularity. */
  public static final class ResultByTime {
    @JsonProperty("period")
    private String period;

    @JsonProperty("total")
    private Object total;

    @JsonProperty("periodDetails")
    private Object periodDetails;

    private ResultByTime() {}

    public String getPeriod() {
      return period;
    }

    public Object getTotal() {
      return total;
    }

    public Object getPeriodDetails() {
      return periodDetails;
    }
  }
}
