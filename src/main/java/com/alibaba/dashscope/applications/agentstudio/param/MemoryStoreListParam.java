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

/**
 * Query params for {@code GET /memory_stores}.
 *
 * <p>The public API has no {@code keyword} filter (that is a console-only capability).
 */
@Data
@SuperBuilder
@EqualsAndHashCode(callSuper = true)
public class MemoryStoreListParam extends FlattenHalfDuplexParamBase {
  @Default private Integer limit = null;
  @Default private String page = null;
  @Default private Boolean includeArchived = null;

  @Override
  public ObjectNode getHttpBody() {
    return AgentStudioJson.mapper().createObjectNode();
  }

  public String toQueryString() {
    StringBuilder sb = new StringBuilder();
    AgentStudioConstants.appendParam(sb, "limit", limit);
    AgentStudioConstants.appendParam(sb, "page", page);
    AgentStudioConstants.appendParam(sb, "include_archived", includeArchived);
    return sb.toString();
  }
}
