// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.List;

/** Which models an API key may call. */
public final class ModelAccessScope {
  @JsonProperty("accessibleModels")
  private List<String> accessibleModels = new ArrayList<>();

  @JsonProperty("allowAllModels")
  private Boolean allowAllModels;

  private ModelAccessScope() {}

  public List<String> getAccessibleModels() {
    return accessibleModels;
  }

  public Boolean getAllowAllModels() {
    return allowAllModels;
  }
}
