// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

/** Delivery information attached to an endpoint event. */
@Data
public class WebhookDelivery {
  @JsonProperty("webhook_id")
  private String webhookId;

  @JsonProperty("status")
  private WebhookDeliveryStatus status;

  @JsonProperty("attempt_count")
  private Integer attemptCount;

  @JsonProperty("delivery_at")
  private String deliveryAt;

  @JsonProperty("finish_at")
  private String finishAt;

  @JsonProperty("failure_reason")
  private String failureReason;
}
