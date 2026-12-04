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

@Data
@SuperBuilder
@EqualsAndHashCode(callSuper = true)
public class VaultCreateParam extends FlattenHalfDuplexParamBase {
  @NonNull private String displayName;
  @Default private Map<String, Object> metadata = null;

  @Override
  public ObjectNode getHttpBody() {
    ObjectNode body = AgentStudioJson.mapper().createObjectNode();
    body.put("display_name", displayName);
    if (metadata != null && !metadata.isEmpty()) {
      body.set("metadata", AgentStudioJson.mapper().valueToTree(metadata));
    }
    addExtraBody(body);
    return body;
  }
}
