// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.happyoyster;

import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.happyoyster.ScriptList;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Serializes a ScriptList request field; null members are omitted (shared mapper keeps nulls). */
final class JsonSupportScript {
  private static final ObjectMapper NON_NULL_MAPPER =
      JsonSupport.mapper().copy().setSerializationInclusion(JsonInclude.Include.NON_NULL);

  private JsonSupportScript() {}

  static JsonNode toJson(ScriptList script) {
    return NON_NULL_MAPPER.valueToTree(script);
  }
}
