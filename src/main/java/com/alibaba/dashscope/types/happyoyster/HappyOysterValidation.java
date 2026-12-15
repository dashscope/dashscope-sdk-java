// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.happyoyster;

/** Minimal pre-I/O validation: presence and url/base64 exclusivity only; server owns caps. */
public final class HappyOysterValidation {
  private HappyOysterValidation() {}

  public static String requireId(String value, String name) {
    if (value == null || value.trim().isEmpty()) {
      throw new IllegalArgumentException(name + " must be set");
    }
    return value;
  }

  public static String requireText(String value, String name) {
    if (value == null || value.trim().isEmpty()) {
      throw new IllegalArgumentException(name + " must be set");
    }
    return value;
  }

  public static ImageRef requireImageRef(ImageRef ref, String name) {
    if (ref == null) {
      throw new IllegalArgumentException(name + " must be set");
    }
    checkImageRef(ref, name);
    return ref;
  }

  public static void checkImageRef(ImageRef ref, String name) {
    boolean hasUrl = ref.getUrl() != null && !ref.getUrl().trim().isEmpty();
    boolean hasBase64 = ref.getBase64() != null && !ref.getBase64().trim().isEmpty();
    if (hasUrl == hasBase64) {
      throw new IllegalArgumentException(name + " requires exactly one of url or base64");
    }
  }
}
