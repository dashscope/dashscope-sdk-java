// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.models;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;

/** One rate-limit window of a model quota; every field is nullable (the wire may omit any). */
public final class RateLimit {
  @JsonProperty("request_limit")
  @JsonAlias("requestLimit")
  private Integer requestLimit;

  @JsonProperty("request_limit_period")
  @JsonAlias("requestLimitPeriod")
  private Integer requestLimitPeriod;

  @JsonProperty("usage_limit")
  @JsonAlias("usageLimit")
  private Integer usageLimit;

  @JsonProperty("usage_limit_field")
  @JsonAlias("usageLimitField")
  private String usageLimitField;

  @JsonProperty("usage_limit_period")
  @JsonAlias("usageLimitPeriod")
  private Integer usageLimitPeriod;

  @JsonProperty("async_user_queue_limit")
  @JsonAlias("asyncUserQueueLimit")
  private Integer asyncUserQueueLimit;

  @JsonProperty("async_user_concurrency_limit")
  @JsonAlias("asyncUserConcurrencyLimit")
  private Integer asyncUserConcurrencyLimit;

  public Integer getRequestLimit() {
    return requestLimit;
  }

  public Integer getRequestLimitPeriod() {
    return requestLimitPeriod;
  }

  public Integer getUsageLimit() {
    return usageLimit;
  }

  public String getUsageLimitField() {
    return usageLimitField;
  }

  public Integer getUsageLimitPeriod() {
    return usageLimitPeriod;
  }

  public Integer getAsyncUserQueueLimit() {
    return asyncUserQueueLimit;
  }

  public Integer getAsyncUserConcurrencyLimit() {
    return asyncUserConcurrencyLimit;
  }
}
