// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.param;

import com.alibaba.dashscope.applications.agentstudio.base.FlattenHalfDuplexParamBase;
import com.alibaba.dashscope.applications.agentstudio.model.Configs.McpServerConfig;
import com.alibaba.dashscope.applications.agentstudio.model.Configs.ModelConfig;
import com.alibaba.dashscope.applications.agentstudio.model.Configs.MultiAgentConfig;
import com.alibaba.dashscope.applications.agentstudio.model.Configs.SkillConfig;
import com.alibaba.dashscope.applications.agentstudio.model.Configs.ToolConfig;
import com.alibaba.dashscope.applications.agentstudio.resource.AgentStudioJson;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Map;
import lombok.Builder.Default;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.SuperBuilder;

@Data
@SuperBuilder
@EqualsAndHashCode(callSuper = true)
public class AgentUpdateParam extends FlattenHalfDuplexParamBase {
  /** Required: must equal the server's current (latest) version, or the update fails with 409. */
  @Default private Integer version = null;

  /** The server rejects an update that omits it (AGENT_005); re-send the current name. */
  @Default private String name = null;

  /** Omit it to leave the stored config untouched; sending one replaces it as a whole. */
  @Default private ModelConfig modelConfig = null;

  @Default private String description = null;
  @Default private String systemPrompt = null;
  @Default private List<ToolConfig> tools = null;
  @Default private List<McpServerConfig> mcpServers = null;
  @Default private List<SkillConfig> skills = null;
  @Default private MultiAgentConfig multiagent = null;
  @Default private Map<String, String> metadata = null;

  @Override
  public ObjectNode getHttpBody() {
    ObjectNode body = AgentStudioJson.mapper().createObjectNode();
    if (version != null) {
      body.put("version", version);
    }
    if (name != null) {
      body.put("name", name);
    }
    if (modelConfig != null) {
      body.set("model", AgentStudioJson.mapper().valueToTree(modelConfig));
    }
    if (description != null) {
      body.put("description", description);
    }
    if (systemPrompt != null) {
      body.put("system", systemPrompt);
    }
    if (tools != null) {
      body.set("tools", AgentStudioJson.mapper().valueToTree(tools));
    }
    if (mcpServers != null) {
      body.set("mcp_servers", AgentStudioJson.mapper().valueToTree(mcpServers));
    }
    if (skills != null) {
      body.set("skills", AgentStudioJson.mapper().valueToTree(skills));
    }
    if (multiagent != null) {
      body.set("multiagent", AgentStudioJson.mapper().valueToTree(multiagent));
    }
    if (metadata != null && !metadata.isEmpty()) {
      body.set("metadata", AgentStudioJson.mapper().valueToTree(metadata));
    }
    addExtraBody(body);
    return body;
  }

  /** The model id, or null when unset; the full config is {@code getModelConfig()}. */
  @Override
  public String getModel() {
    return modelConfig == null ? null : modelConfig.getId();
  }

  /**
   * Alias for calling {@code setModelConfig(ModelConfig)} with {@code ModelConfig.of(modelId)},
   * which clears the parameters stored on the agent.
   */
  public void setModel(String modelId) {
    setModelConfig(ModelConfig.of(modelId));
  }

  @Override
  public void validate() {
    if (version == null) {
      throw new IllegalArgumentException(
          "version is required for update. Call agents().retrieve(agentId) first to obtain the"
              + " current version (server rejects updates that don't match the latest version).");
    }
    if (modelConfig != null && (modelConfig.getId() == null || modelConfig.getId().isEmpty())) {
      throw new IllegalArgumentException("model.id is required, e.g. .model(\"qwen3-max\")");
    }
  }

  /** Adds the {@code model(...)} aliases for {@code modelConfig(...)}. */
  public abstract static class AgentUpdateParamBuilder<
          C extends AgentUpdateParam, B extends AgentUpdateParamBuilder<C, B>>
      extends FlattenHalfDuplexParamBase.FlattenHalfDuplexParamBaseBuilder<C, B> {
    /** Alias for calling {@code modelConfig(ModelConfig)} with {@code ModelConfig.of(modelId)}. */
    public B model(String modelId) {
      return modelConfig(ModelConfig.of(modelId));
    }

    public B model(ModelConfig modelConfig) {
      return modelConfig(modelConfig);
    }
  }
}
