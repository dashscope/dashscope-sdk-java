// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import com.fasterxml.jackson.annotation.JsonProperty;

/** One model-permission entry of a workspace. */
public final class ModelPermission {
  @JsonProperty("model")
  private String model;

  @JsonProperty("name")
  private String name;

  @JsonProperty("permissions")
  private Permissions permissions;

  private ModelPermission() {}

  public String getModel() {
    return model;
  }

  public String getName() {
    return name;
  }

  public Permissions getPermissions() {
    return permissions;
  }

  /** Per-action permission flags on a model. */
  public static final class Permissions {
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
}
