// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.messages;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Thinking config: {@code type} enabled / disabled / adaptive. {@code budget_tokens} is deprecated
 * — prefer {@code output_config.effort}. {@code display=summarized} returns a summary plus
 * signature. Values pass through without hard validation.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public final class ThinkingConfig {
  private String type;

  @JsonProperty("budget_tokens")
  private Integer budgetTokens;

  private String display;

  private ThinkingConfig(Builder b) {
    this.type = b.type;
    this.budgetTokens = b.budgetTokens;
    this.display = b.display;
  }

  public static Builder builder() {
    return new Builder();
  }

  public String getType() {
    return type;
  }

  /** Deprecated on the wire — prefer output_config.effort. */
  public Integer getBudgetTokens() {
    return budgetTokens;
  }

  public String getDisplay() {
    return display;
  }

  public static final class Builder {
    private String type;
    private Integer budgetTokens;
    private String display;

    public Builder type(String type) {
      this.type = type;
      return this;
    }

    public Builder budgetTokens(Integer budgetTokens) {
      this.budgetTokens = budgetTokens;
      return this;
    }

    public Builder display(String display) {
      this.display = display;
      return this;
    }

    public ThinkingConfig build() {
      return new ThinkingConfig(this);
    }
  }
}
