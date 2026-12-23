// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.audio;

import com.alibaba.dashscope.transport.JsonSupport;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Map;

/** Backend model that answers {@code responses} delegations of a Qwen Live session. */
public final class QwenLiveResponsesConfig {
  private final String model;
  private final String instructions;
  private final List<?> tools;
  private final Map<String, Object> parameters;

  private QwenLiveResponsesConfig(Builder b) {
    this.model = b.model;
    this.instructions = b.instructions;
    this.tools = b.tools;
    this.parameters = b.parameters;
  }

  public static Builder builder() {
    return new Builder();
  }

  public String getModel() {
    return model;
  }

  public String getInstructions() {
    return instructions;
  }

  public List<?> getTools() {
    return tools;
  }

  public Map<String, Object> getParameters() {
    return parameters;
  }

  ObjectNode toJson() {
    ObjectNode node = JsonSupport.mapper().createObjectNode();
    QwenLiveJson.merge(node, parameters, "model", "instructions", "tools");
    node.put("model", model);
    if (instructions != null) {
      node.put("instructions", instructions);
    }
    if (tools != null) {
      node.set("tools", JsonSupport.mapper().valueToTree(tools));
    }
    return node;
  }

  public static final class Builder {
    private String model;
    private String instructions;
    private List<?> tools;
    private Map<String, Object> parameters;

    private Builder() {}

    public Builder model(String model) {
      this.model = model;
      return this;
    }

    public Builder instructions(String instructions) {
      this.instructions = instructions;
      return this;
    }

    public Builder tools(List<?> tools) {
      this.tools = tools;
      return this;
    }

    public Builder parameters(Map<String, Object> parameters) {
      this.parameters = parameters;
      return this;
    }

    public QwenLiveResponsesConfig build() {
      QwenLiveJson.requireText(model, "responses.model");
      return new QwenLiveResponsesConfig(this);
    }
  }
}
