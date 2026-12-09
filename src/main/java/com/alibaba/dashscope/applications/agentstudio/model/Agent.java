// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.model;

import com.alibaba.dashscope.applications.agentstudio.common.FlattenResultBase;
import com.alibaba.dashscope.applications.agentstudio.model.Configs.McpServerConfig;
import com.alibaba.dashscope.applications.agentstudio.model.Configs.ModelConfig;
import com.alibaba.dashscope.applications.agentstudio.model.Configs.MultiAgentConfig;
import com.alibaba.dashscope.applications.agentstudio.model.Configs.SkillConfig;
import com.alibaba.dashscope.applications.agentstudio.model.Configs.ToolConfig;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Map;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
public class Agent extends FlattenResultBase {
  @JsonProperty("id")
  private String id;

  @JsonProperty("type")
  private String type;

  @JsonProperty("name")
  private String name;

  @JsonProperty("description")
  private String description;

  @JsonProperty("model")
  private ModelConfig model;

  @JsonProperty("system")
  private String system;

  @JsonProperty("tools")
  private List<ToolConfig> tools;

  @JsonProperty("skills")
  private List<SkillConfig> skills;

  @JsonProperty("mcp_servers")
  private List<McpServerConfig> mcpServers;

  @JsonProperty("multiagent")
  private MultiAgentConfig multiagent;

  @JsonProperty("version")
  private Integer version;

  @JsonProperty("metadata")
  private Map<String, String> metadata;

  @JsonProperty("workspace_id")
  private String workspaceId;

  @JsonProperty("archived_at")
  private String archivedAt;

  @JsonProperty("created_at")
  private String createdAt;

  @JsonProperty("updated_at")
  private String updatedAt;

  public String getSystemPrompt() {
    return system;
  }
}
