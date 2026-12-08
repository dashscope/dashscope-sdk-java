// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import com.fasterxml.jackson.annotation.JsonProperty;

/** One time bucket of a billing trend; total/details shapes vary by granularity. */
public final class ResultByTime {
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
