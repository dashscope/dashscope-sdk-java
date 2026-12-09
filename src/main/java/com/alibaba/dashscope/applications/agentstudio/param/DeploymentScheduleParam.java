// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.param;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Builder;
import lombok.Data;
import lombok.NonNull;

@Data
@Builder
public class DeploymentScheduleParam {
  public static final String TYPE_CRON = "cron";

  @NonNull
  @JsonProperty("type")
  private String type;

  @NonNull
  @JsonProperty("expression")
  private String expression;

  @NonNull
  @JsonProperty("timezone")
  private String timezone;
}
