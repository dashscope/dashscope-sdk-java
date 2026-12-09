// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

@Data
public class DeploymentSchedule {
  @JsonProperty("type")
  private String type;

  @JsonProperty("expression")
  private String expression;

  @JsonProperty("timezone")
  private String timezone;

  @JsonProperty("last_run_at")
  private String lastRunAt;

  @JsonProperty("next_run_at")
  private String nextRunAt;
}
