// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import com.fasterxml.jackson.annotation.JsonProperty;

/** One group-by total row of a billing trend. */
public final class GroupByTotal {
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
