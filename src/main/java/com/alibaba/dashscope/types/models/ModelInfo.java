// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.models;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Context/token limits of a model. Every field is nullable: null means unlimited or not applicable
 * for that model.
 */
public final class ModelInfo {
  @JsonProperty("context_window")
  @JsonAlias("contextWindow")
  private Integer contextWindow;

  @JsonProperty("max_input_tokens")
  @JsonAlias("maxInputTokens")
  private Integer maxInputTokens;

  @JsonProperty("max_output_tokens")
  @JsonAlias("maxOutputTokens")
  private Integer maxOutputTokens;

  @JsonProperty("max_reasoning_tokens")
  @JsonAlias("maxReasoningTokens")
  private Integer maxReasoningTokens;

  @JsonProperty("reasoning_max_input_tokens")
  @JsonAlias("reasoningMaxInputTokens")
  private Integer reasoningMaxInputTokens;

  @JsonProperty("reasoning_max_output_tokens")
  @JsonAlias("reasoningMaxOutputTokens")
  private Integer reasoningMaxOutputTokens;

  public Integer getContextWindow() {
    return contextWindow;
  }

  public Integer getMaxInputTokens() {
    return maxInputTokens;
  }

  public Integer getMaxOutputTokens() {
    return maxOutputTokens;
  }

  public Integer getMaxReasoningTokens() {
    return maxReasoningTokens;
  }

  public Integer getReasoningMaxInputTokens() {
    return reasoningMaxInputTokens;
  }

  public Integer getReasoningMaxOutputTokens() {
    return reasoningMaxOutputTokens;
  }
}
