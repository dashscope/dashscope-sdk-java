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
import lombok.experimental.SuperBuilder;

/** Partial update that publishes a new version; an empty body leaves the version unchanged. */
@Data
@SuperBuilder
@EqualsAndHashCode(callSuper = true)
public class DynamicWorkflowUpdateParam extends FlattenHalfDuplexParamBase {
  @Override
  public boolean shouldSerializeExplicitNulls() {
    return Boolean.TRUE.equals(clearDescription) || Boolean.TRUE.equals(clearInputSchema);
  }

  @Override
  public ObjectNode getHttpBody() {
    if (description != null && Boolean.TRUE.equals(clearDescription)) {
      throw new IllegalArgumentException("description and clearDescription cannot both be set");
    }
    if (inputSchema != null && Boolean.TRUE.equals(clearInputSchema)) {
      throw new IllegalArgumentException("inputSchema and clearInputSchema cannot both be set");
    }
    ObjectNode body = AgentStudioJson.mapper().createObjectNode();
    if (name != null) {
      body.put("name", name);
    }
    if (script != null) {
      body.put("script", script);
    }
    if (description != null) {
      body.put("description", description);
    } else if (Boolean.TRUE.equals(clearDescription)) {
      body.putNull("description");
    }
    if (inputSchema != null) {
      body.set("input_schema", AgentBridge.toJsonNode(inputSchema));
    } else if (Boolean.TRUE.equals(clearInputSchema)) {
      body.putNull("input_schema");
    }
    addExtraBody(body);
    return body;
  }

  @Default private String name = null;
  @Default private String script = null;
  @Default private String description = null;
  @Default private JsonObject inputSchema = null;
  /** Emit description=null instead of omitting the field. */
  @Default private Boolean clearDescription = false;
  /** Emit input_schema=null to clear the input constraint. */
  @Default private Boolean clearInputSchema = false;
}
