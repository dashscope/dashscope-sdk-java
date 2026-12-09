// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.param;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Builder;
import lombok.Data;
import lombok.NonNull;

@Data
@Builder
public class DeploymentAgentParam {
  @NonNull
  @JsonProperty("id")
  private String id;

  @JsonProperty("version")
  private Integer version;
}
