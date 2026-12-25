// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.shared;

import com.alibaba.dashscope.config.ResolvedConfig;

/**
 * Compatible-mode endpoint derivation shared by resources outside the native {@code /api/v1} tree
 * (spec §2.1): a resolved base URL ending in {@code /api/v1} swaps the suffix for {@code
 * /compatible-mode/v1}; any other base URL (explicit custom root, test doubles) is used as-is.
 */
public final class CompatibleModeSupport {
  private static final String NATIVE_SUFFIX = "/api/v1";
  private static final String COMPATIBLE_SUFFIX = "/compatible-mode/v1";

  private CompatibleModeSupport() {}

  /** Absolute endpoint URL for {@code path} (path starts with "/"). */
  public static String endpoint(ResolvedConfig config, String path) {
    String base = config.getBaseUrl();
    if (base.endsWith(NATIVE_SUFFIX)) {
      return base.substring(0, base.length() - NATIVE_SUFFIX.length()) + COMPATIBLE_SUFFIX + path;
    }
    return base + path;
  }
}
