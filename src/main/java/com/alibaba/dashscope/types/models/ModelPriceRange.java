// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.models;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.List;

/**
 * A named tier of prices (token-range ladder). Without a ladder the gateway reports a single range
 * named {@code Default}.
 */
public final class ModelPriceRange {
  @JsonProperty("prices")
  private List<ModelPrice> prices = new ArrayList<>();

  @JsonProperty("range_name")
  @JsonAlias("rangeName")
  private String rangeName;

  public List<ModelPrice> getPrices() {
    return prices;
  }

  public String getRangeName() {
    return rangeName;
  }
}
