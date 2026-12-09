// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.model;

import com.alibaba.dashscope.applications.agentstudio.common.FlattenResultBase;
import com.alibaba.dashscope.applications.agentstudio.model.Configs.McpServerConfig;
import com.alibaba.dashscope.applications.agentstudio.model.Configs.ModelConfig;
import com.alibaba.dashscope.applications.agentstudio.model.Configs.SkillConfig;
import com.alibaba.dashscope.applications.agentstudio.model.Configs.ToolConfig;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Map;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
public class AgentVersion extends FlattenResultBase {
  @JsonProperty("agent_id")
  private String agentId;

  @JsonProperty("version")
  private Integer version;

  @JsonProperty("config")
  private AgentVersionConfig config;

  @JsonProperty("created_at")
  private String createdAt;

  @Data
  public static class AgentVersionConfig {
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

    @JsonProperty("metadata")
    private Map<String, String> metadata;
  }
}
