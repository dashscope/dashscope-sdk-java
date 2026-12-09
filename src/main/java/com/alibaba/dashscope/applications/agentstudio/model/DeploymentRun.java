// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.model;

import com.alibaba.dashscope.applications.agentstudio.common.FlattenResultBase;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
public class DeploymentRun extends FlattenResultBase {
  @JsonProperty("id")
  private String id;

  @JsonProperty("type")
  private String type;

  @JsonProperty("deployment_id")
  private String deploymentId;

  @JsonProperty("agent")
  private DeploymentAgentReference agent;

  @JsonProperty("session_id")
  private String sessionId;

  @JsonProperty("trigger_source")
  private String triggerSource;

  @JsonProperty("status")
  private String status;

  @JsonProperty("error")
  private DeploymentError error;

  @JsonProperty("started_at")
  private String startedAt;

  @JsonProperty("finished_at")
  private String finishedAt;
}
