// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.List;

/** Auth restrictions attached to an API key. */
public final class ApiKeyAuth {
  @JsonProperty("accessIps")
  private List<String> accessIps = new ArrayList<>();

  @JsonProperty("modelAccessScope")
  private ModelAccessScope modelAccessScope;

  @JsonProperty("type")
  private String type;

  private ApiKeyAuth() {}

  public List<String> getAccessIps() {
    return accessIps;
  }

  public ModelAccessScope getModelAccessScope() {
    return modelAccessScope;
  }

  public String getType() {
    return type;
  }
}
