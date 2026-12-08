// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import com.alibaba.dashscope.types.common.ResponseBase;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.List;

/** Subscription window and per-seat-type totals. */
public final class SubscriptionStats extends ResponseBase {
  @JsonProperty("SubscriptionStartTime")
  private Long subscriptionStartTime;

  @JsonProperty("SubscriptionEndTime")
  private Long subscriptionEndTime;

  @JsonProperty("Items")
  private List<SubscriptionSeatItem> items = new ArrayList<>();

  private SubscriptionStats() {}

  public Long getSubscriptionStartTime() {
    return subscriptionStartTime;
  }

  public Long getSubscriptionEndTime() {
    return subscriptionEndTime;
  }

  public List<SubscriptionSeatItem> getItems() {
    return items;
  }
}
