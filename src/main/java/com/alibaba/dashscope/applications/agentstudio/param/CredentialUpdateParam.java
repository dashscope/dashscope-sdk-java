// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.param;

import com.alibaba.dashscope.applications.agentstudio.base.FlattenHalfDuplexParamBase;
import com.alibaba.dashscope.applications.agentstudio.resource.AgentStudioJson;
import com.google.gson.JsonObject;
import java.util.Map;
import lombok.Builder.Default;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.SuperBuilder;

@Data
@SuperBuilder
@EqualsAndHashCode(callSuper = true)
public class CredentialUpdateParam extends FlattenHalfDuplexParamBase {
  @Default private JsonObject auth = null;
  @Default private String displayName = null;
  @Default private Map<String, Object> metadata = null;

  @Override
  public JsonObject getHttpBody() {
    JsonObject body = new JsonObject();
    if (auth != null) {
      body.add("auth", auth);
    }
    if (displayName != null) {
      body.addProperty("display_name", displayName);
    }
    if (metadata != null) {
      body.add("metadata", AgentStudioJson.toGsonTree(metadata));
    }
    addExtraBody(body);
    return body;
  }
}
