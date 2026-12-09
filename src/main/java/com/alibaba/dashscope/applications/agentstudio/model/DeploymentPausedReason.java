// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

@Data
public class DeploymentPausedReason {
  @JsonProperty("type")
  private String type;

  @JsonProperty("error")
  private DeploymentError error;
}
