// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.finetunes;

import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import com.alibaba.dashscope.types.common.ResponseBase;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** Envelope wiring shared by the compress services (FineTunesService.fillFromFlat parity). */
final class CompressSupport {
  private CompressSupport() {}

  static void fillFromFlat(ResponseBase result, ObjectNode flat, ResponseEnvelope envelope) {
    String requestId = textOrNull(flat.get("request_id"));
    if (requestId == null) {
      requestId = JsonSupport.requestId(null, envelope.getHeaders());
    }
    result.fillEnvelope(
        requestId,
        envelope.getStatusCode(),
        textOrNull(flat.get("code")),
        textOrNull(flat.get("message")),
        envelope.getHeaders());
  }

  static String textOrNull(JsonNode node) {
    return node != null && node.isTextual() ? node.asText() : null;
  }

  static int intOr(JsonNode node, int fallback) {
    return node != null && node.isNumber() ? node.asInt() : fallback;
  }
}
