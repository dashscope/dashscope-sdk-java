// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Per-action permission flags on a model. */
public final class Permissions {
  @JsonProperty("inference")
  private Boolean inference;

  @JsonProperty("fineTune")
  private Boolean fineTune;

  @JsonProperty("deploy")
  private Boolean deploy;

  private Permissions() {}

  public Boolean getInference() {
    return inference;
  }

  public Boolean getFineTune() {
    return fineTune;
  }

  public Boolean getDeploy() {
    return deploy;
  }
}
