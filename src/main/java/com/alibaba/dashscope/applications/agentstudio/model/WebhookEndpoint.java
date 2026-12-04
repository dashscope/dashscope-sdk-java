// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.model;

import com.alibaba.dashscope.applications.agentstudio.common.FlattenResultBase;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** Managed Agent webhook endpoint. */
@Data
@EqualsAndHashCode(callSuper = true)
public class WebhookEndpoint extends FlattenResultBase {
  @JsonProperty("id")
  private String id;

  @JsonProperty("description")
  private String description;

  @JsonProperty("url")
  private String url;

  @JsonProperty("events")
  private List<String> events;

  @JsonProperty("status")
  private WebhookStatus status;

  @JsonProperty("disabled_reason")
  private WebhookDisabledReason disabledReason;

  @JsonProperty("consecutive_fail")
  private Integer consecutiveFail;

  @JsonProperty("last_success_at")
  private String lastSuccessAt;

  @JsonProperty("last_failure_at")
  private String lastFailureAt;

  @JsonProperty("signing_secret")
  private String signingSecret;

  @JsonProperty("created_at")
  private String createdAt;

  @JsonProperty("updated_at")
  private String updatedAt;
}
