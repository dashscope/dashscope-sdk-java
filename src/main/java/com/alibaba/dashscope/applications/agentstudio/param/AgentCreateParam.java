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
import lombok.NonNull;
import lombok.experimental.SuperBuilder;

@Data
@SuperBuilder
@EqualsAndHashCode(callSuper = true)
public class AgentCreateParam extends FlattenHalfDuplexParamBase {
  @NonNull private String name;

  /** Required: the model and its inference parameters. */
  @NonNull private ModelConfig modelConfig;

  @Default private String description = null;
  @Default private String systemPrompt = null;
  @Default private List<ToolConfig> tools = null;
  @Default private List<McpServerConfig> mcpServers = null;
  @Default private List<SkillConfig> skills = null;
  @Default private MultiAgentConfig multiagent = null;
  @Default private Map<String, String> metadata = null;

  /** The model id; the full config is {@code getModelConfig()}. */
  @Override
  public String getModel() {
    return modelConfig.getId();
  }

  /** Alias for calling {@code setModelConfig(ModelConfig)} with {@code ModelConfig.of(modelId)}. */
  public void setModel(String modelId) {
    setModelConfig(ModelConfig.of(modelId));
  }

  @Override
  public void validate() {
    if (modelConfig == null || modelConfig.getId() == null || modelConfig.getId().isEmpty()) {
      throw new IllegalArgumentException("model.id is required, e.g. .model(\"qwen3-max\")");
    }
  }

  @Override
  public ObjectNode getHttpBody() {
    ObjectNode body = AgentStudioJson.mapper().createObjectNode();
    body.put("name", name);
    body.set("model", AgentStudioJson.mapper().valueToTree(modelConfig));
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

  /** Adds the {@code model(...)} aliases for {@code modelConfig(...)}. */
  public abstract static class AgentCreateParamBuilder<
          C extends AgentCreateParam, B extends AgentCreateParamBuilder<C, B>>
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
