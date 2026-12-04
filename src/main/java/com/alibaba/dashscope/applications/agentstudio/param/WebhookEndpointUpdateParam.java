// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.param;

import com.alibaba.dashscope.applications.agentstudio.base.FlattenHalfDuplexParamBase;
import com.alibaba.dashscope.applications.agentstudio.resource.AgentStudioJson;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import lombok.Builder.Default;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.SuperBuilder;

/** Parameters for updating a webhook endpoint. */
@Data
@SuperBuilder
@EqualsAndHashCode(callSuper = true)
public class WebhookEndpointUpdateParam extends FlattenHalfDuplexParamBase {
  @Default private String description = null;
  @Default private String url = null;
  @Default private List<String> events = null;

  @Override
  public ObjectNode getHttpBody() {
    ObjectNode body = AgentStudioJson.mapper().createObjectNode();
    if (description != null) {
      body.put("description", description);
    }
    if (url != null) {
      body.put("url", url);
    }
    if (events != null) {
      body.set("events", AgentStudioJson.mapper().valueToTree(events));
    }
    addExtraBody(body);
    return body;
  }
}
