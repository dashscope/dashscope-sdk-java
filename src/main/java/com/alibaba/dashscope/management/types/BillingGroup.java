// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.List;

/** One billing group row of the overview. Amounts stay strings — the wire sends decimal text. */
public final class BillingGroup {
  @JsonProperty("key")
  private String key;

  @JsonProperty("name")
  private String name;

  @JsonProperty("articleCodes")
  private List<String> articleCodes = new ArrayList<>();

  @JsonProperty("amount")
  private String amount;

  @JsonProperty("percentage")
  private String percentage;

  private BillingGroup() {}

  public String getKey() {
    return key;
  }

  public String getName() {
    return name;
  }

  public List<String> getArticleCodes() {
    return articleCodes;
  }

  public String getAmount() {
    return amount;
  }

  public String getPercentage() {
    return percentage;
  }
}
