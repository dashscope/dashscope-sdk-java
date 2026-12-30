// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.model;

import com.alibaba.dashscope.applications.agentstudio.common.FlattenResultBase;
import com.alibaba.dashscope.applications.agentstudio.message.Message;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Map;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
public class Deployment extends FlattenResultBase {
  @JsonProperty("id")
  private String id;

  @JsonProperty("type")
  private String type;

  @JsonProperty("name")
  private String name;

  @JsonProperty("description")
  private String description;

  @JsonProperty("agent")
  private Agent agent;

  @JsonProperty("environment_id")
  private String environmentId;

  @JsonProperty("schedule")
  private DeploymentSchedule schedule;

  @JsonProperty("initial_events")
  private List<Message> initialEvents;

  @JsonProperty("resources")
  private List<DeploymentResource> resources;

  @JsonProperty("sandbox")
  private DeploymentSandbox sandbox;

  @JsonProperty("vault_ids")
  private List<String> vaultIds;

  @JsonProperty("environment_variables")
  private Map<String, String> environmentVariables;

  @JsonProperty("metadata")
  private Map<String, String> metadata;

  @JsonProperty("status")
  private String status;

  @JsonProperty("paused_reason")
  private DeploymentPausedReason pausedReason;

  @JsonProperty("archived_at")
  private String archivedAt;

  @JsonProperty("created_at")
  private String createdAt;

  @JsonProperty("updated_at")
  private String updatedAt;
}
