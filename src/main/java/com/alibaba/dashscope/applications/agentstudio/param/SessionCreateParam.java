// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.param;

import com.alibaba.dashscope.applications.agentstudio.base.FlattenHalfDuplexParamBase;
import com.alibaba.dashscope.applications.agentstudio.resource.AgentStudioJson;
import com.google.gson.JsonObject;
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
  public JsonObject getHttpBody() {
    JsonObject body = new JsonObject();
    body.add("agent", SessionAgent.toJsonElement(agent));
    if (environmentId != null) {
      body.addProperty("environment_id", environmentId);
    }
    if (title != null) {
      body.addProperty("title", title);
    }
    if (resources != null && !resources.isEmpty()) {
      body.add("resources", AgentStudioJson.toGsonTree(resources));
    }
    if (vaultIds != null && !vaultIds.isEmpty()) {
      body.add("vault_ids", AgentStudioJson.toGsonTree(vaultIds));
    }
    if (environmentVariables != null && !environmentVariables.isEmpty()) {
      body.add("environment_variables", AgentStudioJson.toGsonTree(environmentVariables));
    }
    if (mcpConfigs != null && !mcpConfigs.isEmpty()) {
      body.add("mcp_configs", AgentStudioJson.toGsonTree(mcpConfigs));
    }
    if (metadata != null && !metadata.isEmpty()) {
      body.add("metadata", AgentStudioJson.toGsonTree(metadata));
    }
    addExtraBody(body);
    return body;
  }
}
