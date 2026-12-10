// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.messages;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Map;

/** Output config: {@code effort} (replaces thinking.budget_tokens) + structured-output format. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public final class OutputConfig {
  private String effort;
  private Map<String, Object> format;

  private OutputConfig(Builder b) {
    this.effort = b.effort;
    this.format = b.format;
  }

  public static Builder builder() {
    return new Builder();
  }

  public String getEffort() {
    return effort;
  }

  public Map<String, Object> getFormat() {
    return format;
  }

  public static final class Builder {
    private String effort;
    private Map<String, Object> format;

    public Builder effort(String effort) {
      this.effort = effort;
      return this;
    }

    public Builder format(Map<String, Object> format) {
      this.format = format;
      return this;
    }

    public OutputConfig build() {
      return new OutputConfig(this);
    }
  }
}
