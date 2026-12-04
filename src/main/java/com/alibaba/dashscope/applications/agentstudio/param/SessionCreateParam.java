// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.param;

import com.alibaba.dashscope.applications.agentstudio.base.FlattenHalfDuplexParamBase;
import com.alibaba.dashscope.applications.agentstudio.resource.AgentBridge;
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
public class SessionCreateParam extends FlattenHalfDuplexParamBase {
  /** Agent ID string, override Map, or SessionAgent. See {@link SessionAgent}. */
  @NonNull private Object agent;

  @Default private String environmentId = null;
  @Default private String title = null;
  @Default private List<Map<String, Object>> resources = null;
  @Default private List<String> vaultIds = null;
  @Default private Map<String, String> environmentVariables = null;
  @Default private List<Map<String, Object>> mcpConfigs = null;
  @Default private Map<String, String> metadata = null;

  @Override
  public ObjectNode getHttpBody() {
    ObjectNode body = AgentStudioJson.mapper().createObjectNode();
    body.set("agent", AgentBridge.toJsonNode(SessionAgent.toJsonElement(agent)));
    if (environmentId != null) {
      body.put("environment_id", environmentId);
    }
    if (title != null) {
      body.put("title", title);
    }
    if (resources != null && !resources.isEmpty()) {
      body.set("resources", AgentStudioJson.mapper().valueToTree(resources));
    }
    if (vaultIds != null && !vaultIds.isEmpty()) {
      body.set("vault_ids", AgentStudioJson.mapper().valueToTree(vaultIds));
    }
    if (environmentVariables != null && !environmentVariables.isEmpty()) {
      body.set("environment_variables", AgentStudioJson.mapper().valueToTree(environmentVariables));
    }
    if (mcpConfigs != null && !mcpConfigs.isEmpty()) {
      body.set("mcp_configs", AgentStudioJson.mapper().valueToTree(mcpConfigs));
    }
    if (metadata != null && !metadata.isEmpty()) {
      body.set("metadata", AgentStudioJson.mapper().valueToTree(metadata));
    }
    addExtraBody(body);
    return body;
  }
}
