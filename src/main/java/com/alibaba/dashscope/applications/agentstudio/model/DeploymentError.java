// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

@Data
public class DeploymentError {
  @JsonProperty("code")
  private String code;

  @JsonProperty("message")
  private String message;
}
