// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.happyoyster;

import com.alibaba.dashscope.types.happyoyster.ImageRef;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** Serializes an ImageRef request field; null members are omitted. */
final class JsonSupportImage {
  private JsonSupportImage() {}

  static ObjectNode toJson(ImageRef ref) {
    ObjectNode node = JsonBody.object();
    if (ref.getUrl() != null) {
      node.put("url", ref.getUrl());
    }
    if (ref.getBase64() != null) {
      node.put("base64", ref.getBase64());
    }
    if (ref.getReferenceType() != null) {
      node.put("referenceType", ref.getReferenceType());
    }
    return node;
  }
}
