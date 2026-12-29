// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.shared;

import com.alibaba.dashscope.config.ResolvedConfig;

/**
 * Anthropic-root endpoint derivation (spec §1.2): a resolved base URL ending in {@code /api/v1}
 * swaps the suffix for {@code /apps/anthropic}; any other base URL (explicit custom root, test
 * doubles) is used as-is. The wire path {@code /v1/messages} is appended by the caller — the root
 * never ends in {@code /v1}, so no double write.
 */
public final class AnthropicEndpointSupport {
  private static final String NATIVE_SUFFIX = "/api/v1";
  private static final String ANTHROPIC_SUFFIX = "/apps/anthropic";

  private AnthropicEndpointSupport() {}

  public static String endpoint(ResolvedConfig config, String path) {
    String base = config.getBaseUrl();
    if (base.endsWith(NATIVE_SUFFIX)) {
      return base.substring(0, base.length() - NATIVE_SUFFIX.length()) + ANTHROPIC_SUFFIX + path;
    }
    return base + path;
  }
}
