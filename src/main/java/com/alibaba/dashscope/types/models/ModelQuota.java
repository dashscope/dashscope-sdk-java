// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.models;

import com.alibaba.dashscope.types.common.ResponseBase;
import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;

/** One model's quota entry: the model-level limit plus the workspace-level limit. */
public final class ModelQuota extends ResponseBase {
  @JsonProperty("model")
  private String model;

  @JsonProperty("workspace_id")
  @JsonAlias("workspaceId")
  private String workspaceId;

  @JsonProperty("model_limit")
  @JsonAlias("modelLimit")
  private RateLimit modelLimit;

  @JsonProperty("workspace_limit")
  @JsonAlias("workspaceLimit")
  private RateLimit workspaceLimit;

  public String getModel() {
    return model;
  }

  public String getWorkspaceId() {
    return workspaceId;
  }

  public RateLimit getModelLimit() {
    return modelLimit;
  }

  public RateLimit getWorkspaceLimit() {
    return workspaceLimit;
  }
}
