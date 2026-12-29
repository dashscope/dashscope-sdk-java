// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.happyoyster;

import com.alibaba.dashscope.transport.JsonSupport;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** Shared ObjectNode factory for HappyOyster request bodies. */
final class JsonBody {
  private JsonBody() {}

  static ObjectNode object() {
    return JsonSupport.mapper().createObjectNode();
  }
}
