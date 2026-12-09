// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

@Data
public class DeploymentAgentReference {
  @JsonProperty("id")
  private String id;

  @JsonProperty("version")
  private Integer version;
}
