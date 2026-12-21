// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.param;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.alibaba.dashscope.applications.agentstudio.model.DeliveryMode;
import com.google.gson.JsonObject;
import java.util.Collections;
import org.junit.jupiter.api.Test;

/** Delivery-mode wire serialization for the session event send body. */
class SessionEventSendParamTest {

  private static JsonObject message() {
    JsonObject e = new JsonObject();
    e.addProperty("type", "message");
    return e;
  }

  @Test
  void deliverySerializesToLowercaseWire() {
    assertEquals(
        "{\"input\":[{\"type\":\"message\"}],\"delivery\":\"next_turn\"}",
        SessionEventSendParam.builder()
            .input(Collections.singletonList(message()))
            .delivery(DeliveryMode.NEXT_TURN)
            .build()
            .getHttpBody()
            .toString());
    assertEquals(
        "{\"input\":[{\"type\":\"message\"}],\"delivery\":\"steer\"}",
        SessionEventSendParam.builder()
            .input(Collections.singletonList(message()))
            .delivery(DeliveryMode.STEER)
            .build()
            .getHttpBody()
            .toString());
  }

  @Test
  void omittedDeliveryDropsField() {
    assertEquals(
        "{\"input\":[{\"type\":\"message\"}]}",
        SessionEventSendParam.builder()
            .input(Collections.singletonList(message()))
            .build()
            .getHttpBody()
            .toString());
  }
}
