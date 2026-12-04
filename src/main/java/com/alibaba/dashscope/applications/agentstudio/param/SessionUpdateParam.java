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
import lombok.experimental.SuperBuilder;

@Data
@SuperBuilder
@EqualsAndHashCode(callSuper = true)
public class SessionUpdateParam extends FlattenHalfDuplexParamBase {
  @Default private String title = null;
  @Default private Map<String, String> metadata = null;
  @Default private List<String> vaultIds = null;
  @Default private Map<String, String> environmentVariables = null;

  /** Agent config patch (override Map or SessionAgent). See {@link SessionAgent}. */
  @Default private Object agent = null;

  @Default private List<Map<String, Object>> mcpConfigs = null;

  @Override
  public boolean shouldSerializeExplicitNulls() {
    // Preserve null sub-fields inside the agent patch on the wire.
    return agent != null;
  }

  @Override
  public ObjectNode getHttpBody() {
    ObjectNode body = AgentStudioJson.mapper().createObjectNode();
    if (title != null) {
      body.put("title", title);
    }
    if (metadata != null) {
      body.set("metadata", AgentStudioJson.mapper().valueToTree(metadata));
    }
    if (vaultIds != null) {
      body.set("vault_ids", AgentStudioJson.mapper().valueToTree(vaultIds));
    }
    if (environmentVariables != null) {
      body.set("environment_variables", AgentStudioJson.mapper().valueToTree(environmentVariables));
    }
    if (agent != null) {
      body.set("agent", AgentBridge.toJsonNode(SessionAgent.toJsonElement(agent)));
    }
    if (mcpConfigs != null) {
      body.set("mcp_configs", AgentStudioJson.mapper().valueToTree(mcpConfigs));
    }
    addExtraBody(body);
    return body;
  }
}
