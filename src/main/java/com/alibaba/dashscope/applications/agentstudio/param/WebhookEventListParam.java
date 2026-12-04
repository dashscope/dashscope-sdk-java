// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.param;

import com.alibaba.dashscope.applications.agentstudio.AgentStudioConstants;
import com.alibaba.dashscope.applications.agentstudio.base.FlattenHalfDuplexParamBase;
import com.alibaba.dashscope.applications.agentstudio.resource.AgentStudioJson;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.Builder.Default;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.SuperBuilder;

/** Cursor pagination parameters for an endpoint's webhook events. */
@Data
@SuperBuilder
@EqualsAndHashCode(callSuper = true)
public class WebhookEventListParam extends FlattenHalfDuplexParamBase {
  @Default private Integer limit = null;
  @Default private String page = null;

  @Override
  public ObjectNode getHttpBody() {
    return AgentStudioJson.mapper().createObjectNode();
  }

  public String toQueryString() {
    StringBuilder query = new StringBuilder();
    AgentStudioConstants.appendParam(query, "limit", limit);
    AgentStudioConstants.appendParam(query, "page", page);
    return query.toString();
  }
}
