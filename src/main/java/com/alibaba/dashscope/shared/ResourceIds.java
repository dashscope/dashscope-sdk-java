// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.shared;

/** Path-segment id validation + exactly-once percent-encoding shared by C1/C2 resources. */
public final class ResourceIds {
  private ResourceIds() {}

  public static String encodePathId(String value, String name) {
    if (value == null || value.trim().isEmpty()) {
      throw new IllegalArgumentException(name + " must be a non-empty string");
    }
    if (".".equals(value) || "..".equals(value)) {
      throw new IllegalArgumentException(name + " must not be a relative path segment");
    }
    return UrlEncoding.percentEncode(value, false);
  }
}
