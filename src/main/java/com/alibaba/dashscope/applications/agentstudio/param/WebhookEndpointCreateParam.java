// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.param;

import com.alibaba.dashscope.applications.agentstudio.base.FlattenHalfDuplexParamBase;
import com.alibaba.dashscope.applications.agentstudio.resource.AgentStudioJson;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import lombok.Builder.Default;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NonNull;
import lombok.experimental.SuperBuilder;

/** Parameters for creating a webhook endpoint. */
@Data
@SuperBuilder
@EqualsAndHashCode(callSuper = true)
public class WebhookEndpointCreateParam extends FlattenHalfDuplexParamBase {
  @Default private String description = null;
  @NonNull private String url;
  @NonNull private List<String> events;

  @Override
  public ObjectNode getHttpBody() {
    ObjectNode body = AgentStudioJson.mapper().createObjectNode();
    if (description != null) {
      body.put("description", description);
    }
    body.put("url", url);
    body.set("events", AgentStudioJson.mapper().valueToTree(events));
    addExtraBody(body);
    return body;
  }
}
