// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.audio;

import com.alibaba.dashscope.transport.JsonSupport;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Map;

/** Shared helpers for the Qwen Live configuration builders. */
final class QwenLiveJson {
  private QwenLiveJson() {}

  /**
   * Writes the passthrough map into {@code target}, skipping reserved keys that the typed fields
   * own. A {@code null} value is an explicit-null sentinel and lands on the wire as JSON null.
   */
  static void merge(ObjectNode target, Map<String, Object> extra, String... reserved) {
    if (extra == null) {
      return;
    }
    ObjectMapper mapper = JsonSupport.mapper();
    outer:
    for (Map.Entry<String, Object> e : extra.entrySet()) {
      for (String key : reserved) {
        if (key.equals(e.getKey())) {
          continue outer;
        }
      }
      if (e.getValue() == null) {
        target.putNull(e.getKey());
      } else {
        target.set(e.getKey(), mapper.valueToTree(e.getValue()));
      }
    }
  }

  static String requireText(String value, String field) {
    if (value == null || value.trim().isEmpty()) {
      throw new IllegalArgumentException(field + " must not be blank");
    }
    return value;
  }
}
