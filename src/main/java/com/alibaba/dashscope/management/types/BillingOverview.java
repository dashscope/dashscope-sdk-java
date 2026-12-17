// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import com.alibaba.dashscope.types.common.ResponseBase;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.List;

/** Billing overview for one month, grouped by the requested dimension. */
public final class BillingOverview extends ResponseBase {
  @JsonProperty("currency")
  private String currency;

  @JsonProperty("totalAmount")
  private String totalAmount;

  @JsonProperty("pretaxAmount")
  private String pretaxAmount;

  @JsonProperty("taxAmount")
  private String taxAmount;

  @JsonProperty("groups")
  private List<BillingGroup> groups = new ArrayList<>();

  private BillingOverview() {}

  public String getCurrency() {
    return currency;
  }

  public String getTotalAmount() {
    return totalAmount;
  }

  public String getPretaxAmount() {
    return pretaxAmount;
  }

  public String getTaxAmount() {
    return taxAmount;
  }

  public List<BillingGroup> getGroups() {
    return groups;
  }

  /** One billing group row of the overview. Amounts stay strings — the wire sends decimal text. */
  public static final class BillingGroup {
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
}
