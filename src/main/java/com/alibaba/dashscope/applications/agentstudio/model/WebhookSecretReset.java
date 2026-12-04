// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.model;

import com.alibaba.dashscope.applications.agentstudio.common.FlattenResultBase;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** Result returned after resetting a webhook signing secret. */
@Data
@EqualsAndHashCode(callSuper = true)
public class WebhookSecretReset extends FlattenResultBase {
  @JsonProperty("id")
  private String id;

  @JsonProperty("signing_secret")
  private String signingSecret;

  @JsonProperty("updated_at")
  private String updatedAt;
}
