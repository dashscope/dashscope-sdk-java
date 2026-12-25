// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.responses;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Thinking control. {@code effort} tiers: none / minimal / low / medium / high / xhigh / max.
 * Per-model support and defaults differ (qwen4-max defaults high; qwen3.8 series default xhigh;
 * deepseek/glm/kimi vary) — tiers are NOT hard-validated so new tiers pass through. {@code
 * summary="auto"} (qwen4-max) returns a summary + encrypted_content.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public final class Reasoning {
  private String effort;
  private String summary;

  private Reasoning() {} // Jackson instantiator for gateway echoes on StoredResponse

  private Reasoning(Builder b) {
    this.effort = b.effort;
    this.summary = b.summary;
  }

  public static Builder builder() {
    return new Builder();
  }

  public String getEffort() {
    return effort;
  }

  public String getSummary() {
    return summary;
  }

  public static final class Builder {
    private String effort;
    private String summary;

    public Builder effort(String effort) {
      this.effort = effort;
      return this;
    }

    public Builder summary(String summary) {
      this.summary = summary;
      return this;
    }

    public Reasoning build() {
      return new Reasoning(this);
    }
  }
}
