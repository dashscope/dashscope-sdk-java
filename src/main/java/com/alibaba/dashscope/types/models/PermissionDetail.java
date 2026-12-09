// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.models;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;

/** Per-action authorization flags of a model; every flag is nullable (the wire may omit any). */
public final class PermissionDetail {
  @JsonProperty("inference")
  private Boolean inference;

  @JsonProperty("fine_tune")
  @JsonAlias("fineTune")
  private Boolean fineTune;

  @JsonProperty("deploy")
  private Boolean deploy;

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
