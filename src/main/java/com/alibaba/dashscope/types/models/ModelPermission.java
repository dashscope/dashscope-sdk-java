// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.models;

import com.alibaba.dashscope.types.common.ResponseBase;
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
}
