// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.param;

import com.alibaba.dashscope.applications.agentstudio.base.FlattenHalfDuplexParamBase;
import com.alibaba.dashscope.applications.agentstudio.resource.AgentBridge;
import com.alibaba.dashscope.applications.agentstudio.resource.AgentStudioJson;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.gson.JsonObject;
import lombok.Builder.Default;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NonNull;
import lombok.experimental.SuperBuilder;

/** Create and publish version 1; script and schema validation is performed by the server. */
@Data
@SuperBuilder
@EqualsAndHashCode(callSuper = true)
public class DynamicWorkflowCreateParam extends FlattenHalfDuplexParamBase {
  @Override
  public ObjectNode getHttpBody() {
    ObjectNode body = AgentStudioJson.mapper().createObjectNode();
    body.put("name", name);
    body.put("script", script);
    if (description != null) {
      body.put("description", description);
    }
    if (inputSchema != null) {
      body.set("input_schema", AgentBridge.toJsonNode(inputSchema));
    }
    addExtraBody(body);
    return body;
  }

  @NonNull private String name;
  @NonNull private String script;
  @Default private String description = null;
  @Default private JsonObject inputSchema = null;
}
