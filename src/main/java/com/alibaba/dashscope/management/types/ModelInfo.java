// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Token-window limits of a management model entry. */
public final class ModelInfo {
  @JsonProperty("contextWindow")
  private Long contextWindow;

  @JsonProperty("maxInputTokens")
  private Long maxInputTokens;

  @JsonProperty("maxOutputTokens")
  private Long maxOutputTokens;

  @JsonProperty("maxReasoningTokens")
  private Long maxReasoningTokens;

  @JsonProperty("reasoningMaxInputTokens")
  private Long reasoningMaxInputTokens;

  @JsonProperty("reasoningMaxOutputTokens")
  private Long reasoningMaxOutputTokens;

  private ModelInfo() {}

  public Long getContextWindow() {
    return contextWindow;
  }

  public Long getMaxInputTokens() {
    return maxInputTokens;
  }

  public Long getMaxOutputTokens() {
    return maxOutputTokens;
  }

  public Long getMaxReasoningTokens() {
    return maxReasoningTokens;
  }

  public Long getReasoningMaxInputTokens() {
    return reasoningMaxInputTokens;
  }

  public Long getReasoningMaxOutputTokens() {
    return reasoningMaxOutputTokens;
  }
}
