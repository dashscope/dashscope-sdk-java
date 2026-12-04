// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.model;

import com.alibaba.dashscope.applications.agentstudio.common.FlattenResultBase;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** Webhook event envelope returned by test and endpoint event APIs. */
@Data
@EqualsAndHashCode(callSuper = true)
public class WebhookEvent extends FlattenResultBase {
  @JsonProperty("type")
  private String type;

  @JsonProperty("id")
  private String id;

  @JsonProperty("created_at")
  private String createdAt;

  @JsonProperty("data")
  private WebhookEventData data;

  @JsonProperty("delivery")
  private WebhookDelivery delivery;
}
