// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.param;

import com.alibaba.dashscope.applications.agentstudio.base.FlattenHalfDuplexParamBase;
import com.alibaba.dashscope.applications.agentstudio.model.DeliveryMode;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;
import lombok.Builder.Default;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NonNull;
import lombok.experimental.SuperBuilder;

@Data
@SuperBuilder
@EqualsAndHashCode(callSuper = true)
public class SessionEventSendParam extends FlattenHalfDuplexParamBase {
  @NonNull private List<JsonObject> input;

  /** How to deliver a message sent while a turn is running. */
  @Default private DeliveryMode delivery = null;

  @Override
  public JsonObject getHttpBody() {
    JsonObject body = new JsonObject();
    JsonArray arr = new JsonArray();
    for (JsonObject event : input) {
      arr.add(event);
    }
    body.add("input", arr);
    if (delivery != null) {
      body.addProperty("delivery", delivery.wire());
    }
    addExtraBody(body);
    return body;
  }
}
