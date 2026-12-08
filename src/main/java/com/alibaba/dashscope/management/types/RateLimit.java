// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import com.fasterxml.jackson.annotation.JsonProperty;

/** One rate-limit dimension of a model or workspace limit. */
public final class RateLimit {
  @JsonProperty("requestLimit")
  private Long requestLimit;

  @JsonProperty("requestLimitPeriod")
  private String requestLimitPeriod;

  @JsonProperty("usageLimit")
  private Long usageLimit;

  @JsonProperty("usageLimitField")
  private String usageLimitField;

  @JsonProperty("usageLimitPeriod")
  private String usageLimitPeriod;

  @JsonProperty("asyncUserQueueLimit")
  private Long asyncUserQueueLimit;

  @JsonProperty("asyncUserConcurrencyLimit")
  private Long asyncUserConcurrencyLimit;

  private RateLimit() {}

  public Long getRequestLimit() {
    return requestLimit;
  }

  public String getRequestLimitPeriod() {
    return requestLimitPeriod;
  }

  public Long getUsageLimit() {
    return usageLimit;
  }

  public String getUsageLimitField() {
    return usageLimitField;
  }

  public String getUsageLimitPeriod() {
    return usageLimitPeriod;
  }

  public Long getAsyncUserQueueLimit() {
    return asyncUserQueueLimit;
  }

  public Long getAsyncUserConcurrencyLimit() {
    return asyncUserConcurrencyLimit;
  }
}
