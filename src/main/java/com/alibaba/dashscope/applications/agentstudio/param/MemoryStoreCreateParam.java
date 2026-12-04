// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.param;

import com.alibaba.dashscope.applications.agentstudio.base.FlattenHalfDuplexParamBase;
import com.alibaba.dashscope.applications.agentstudio.resource.AgentStudioJson;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Map;
import lombok.Builder.Default;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NonNull;
import lombok.experimental.SuperBuilder;

/**
 * Request body for {@code POST /memory_stores}.
 *
 * <p>{@code name} must contain 1..255 characters; names may repeat within a workspace, and the
 * session mount slug {@code /mnt/memory/<name>/} is derived from it. {@code description} is passed
 * to the agent — write it for the model, not for humans.
 */
@Data
@SuperBuilder
@EqualsAndHashCode(callSuper = true)
public class MemoryStoreCreateParam extends FlattenHalfDuplexParamBase {
  @NonNull private String name;
  @Default private String description = null;
  @Default private Map<String, Object> metadata = null;

  @Override
  public ObjectNode getHttpBody() {
    ObjectNode body = AgentStudioJson.mapper().createObjectNode();
    body.put("name", name);
    if (description != null) {
      body.put("description", description);
    }
    if (metadata != null) {
      body.set("metadata", AgentStudioJson.mapper().valueToTree(metadata));
    }
    addExtraBody(body);
    return body;
  }
}
