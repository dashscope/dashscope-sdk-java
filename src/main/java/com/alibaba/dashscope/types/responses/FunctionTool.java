// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.responses;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Map;

/** Client-executed function tool: the model emits function_call items for the caller to run. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public final class FunctionTool {
  private final String type = "function";
  private String name;
  private String description;
  private Map<String, Object> parameters;
  private Boolean strict;

  private FunctionTool(Builder b) {
    this.name = b.name;
    this.description = b.description;
    this.parameters = b.parameters;
    this.strict = b.strict;
  }

  public static Builder builder() {
    return new Builder();
  }

  public String getType() {
    return type;
  }

  public String getName() {
    return name;
  }

  public String getDescription() {
    return description;
  }

  public Map<String, Object> getParameters() {
    return parameters;
  }

  public Boolean getStrict() {
    return strict;
  }

  public static final class Builder {
    private String name;
    private String description;
    private Map<String, Object> parameters;
    private Boolean strict;

    public Builder name(String name) {
      this.name = name;
      return this;
    }

    public Builder description(String description) {
      this.description = description;
      return this;
    }

    public Builder parameters(Map<String, Object> parameters) {
      this.parameters = parameters;
      return this;
    }

    public Builder strict(Boolean strict) {
      this.strict = strict;
      return this;
    }

    public FunctionTool build() {
      return new FunctionTool(this);
    }
  }
}
