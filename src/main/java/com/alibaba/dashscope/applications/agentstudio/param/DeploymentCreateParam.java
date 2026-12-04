// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.param;

import com.alibaba.dashscope.applications.agentstudio.base.FlattenHalfDuplexParamBase;
import com.alibaba.dashscope.applications.agentstudio.resource.AgentBridge;
import com.alibaba.dashscope.applications.agentstudio.resource.AgentStudioJson;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.gson.JsonObject;
import java.util.LinkedHashMap;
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
public class DeploymentCreateParam extends FlattenHalfDuplexParamBase {
  @NonNull private String name;
  @Default private String description = null;
  @NonNull private DeploymentAgentParam agent;
  @Default private String environmentId = null;
  @Default private DeploymentScheduleParam schedule = null;
  @NonNull private List<JsonObject> initialEvents;
  @Default private List<DeploymentResourceParam> resources = null;
  @Default private List<String> vaultIds = null;
  @Default private Map<String, String> environmentVariables = null;
  @Default private Map<String, String> metadata = null;

  @Override
  public ObjectNode getHttpBody() {
    ObjectNode body = AgentStudioJson.mapper().createObjectNode();
    body.put("name", name);
    if (description != null) {
      body.put("description", description);
    }
    body.set("agent", AgentStudioJson.mapper().valueToTree(agent));
    if (environmentId != null) {
      body.put("environment_id", environmentId);
    }
    if (schedule != null) {
      body.set("schedule", AgentStudioJson.mapper().valueToTree(schedule));
    }
    ArrayNode events = AgentStudioJson.mapper().createArrayNode();
    for (JsonObject event : initialEvents) {
      events.add(AgentBridge.toJsonNode(event));
    }
    body.set("initial_events", events);
    if (resources != null) {
      ArrayNode resourceItems = AgentStudioJson.mapper().createArrayNode();
      for (DeploymentResourceParam resource : resources) {
        resourceItems.add(AgentStudioJson.mapper().valueToTree(resource));
      }
      body.set("resources", resourceItems);
    }
    if (vaultIds != null) {
      ArrayNode vaultItems = AgentStudioJson.mapper().createArrayNode();
      for (String vaultId : vaultIds) {
        vaultItems.add(vaultId);
      }
      body.set("vault_ids", vaultItems);
    }
    if (environmentVariables != null) {
      body.set(
          "environment_variables",
          AgentStudioJson.mapper().valueToTree(new LinkedHashMap<>(environmentVariables)));
    }
    if (metadata != null) {
      body.set("metadata", AgentStudioJson.mapper().valueToTree(new LinkedHashMap<>(metadata)));
    }
    addExtraBody(body);
    return body;
  }
}
