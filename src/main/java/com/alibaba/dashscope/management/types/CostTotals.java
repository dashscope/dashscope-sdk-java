// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Aggregate cost totals of a billing trend. */
public final class CostTotals {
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
