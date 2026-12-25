// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.models;

import com.alibaba.dashscope.types.common.ResponseBase;
import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;

/** One model's authorization entry in {@code /models/permissions}. */
public final class ModelPermission extends ResponseBase {
  @JsonProperty("model")
  private String model;

  @JsonProperty("name")
  private String name;

  @JsonProperty("permissions")
  private PermissionDetail permissions;

  public String getModel() {
    return model;
  }

  public String getName() {
    return name;
  }

  public PermissionDetail getPermissions() {
    return permissions;
  }

  /** Per-action authorization flags of a model; every flag is nullable (the wire may omit any). */
  public static final class PermissionDetail {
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
}
