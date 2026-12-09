// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.models;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * One price line of a model. {@code price} stays a String verbatim from the wire — no float
 * conversion, so decimal precision is never lost.
 */
public final class ModelPrice {
  @JsonProperty("type")
  private String type;

  @JsonProperty("price")
  private String price;

  @JsonProperty("price_unit")
  @JsonAlias("priceUnit")
  private String priceUnit;

  @JsonProperty("price_name")
  @JsonAlias("priceName")
  private String priceName;

  public String getType() {
    return type;
  }

  public String getPrice() {
    return price;
  }

  public String getPriceUnit() {
    return priceUnit;
  }

  public String getPriceName() {
    return priceName;
  }
}
