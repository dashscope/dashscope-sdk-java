// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.param;

import com.alibaba.dashscope.applications.agentstudio.base.FlattenHalfDuplexParamBase;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;
import lombok.Builder.Default;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.SuperBuilder;

/**
 * Request body for editing a waiting session message (agentstudio steering inbox): {@code content}
 * plus {@code expectedVersion} for optimistic concurrency.
 */
@Data
@SuperBuilder
@EqualsAndHashCode(callSuper = true)
public class InboxPatchParam extends FlattenHalfDuplexParamBase {
  /** Edit only: replacement content blocks. */
  @Default private List<JsonObject> content = null;

  /** Edit only: version conflict check. */
  @Default private Integer expectedVersion = null;

  @Override
  public JsonObject getHttpBody() {
    JsonObject body = new JsonObject();
    if (content != null) {
      JsonArray arr = new JsonArray();
      for (JsonObject block : content) {
        arr.add(block);
      }
      body.add("content", arr);
    }
    if (expectedVersion != null) {
      body.addProperty("expected_version", expectedVersion);
    }
    addExtraBody(body);
    return body;
  }
}
