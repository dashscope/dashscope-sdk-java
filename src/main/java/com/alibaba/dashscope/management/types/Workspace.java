// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import com.fasterxml.jackson.annotation.JsonProperty;

/** One workspace entry. Lenient: unknown fields degrade. */
public final class Workspace {
  @JsonProperty("apiHost")
  private String apiHost;

  @JsonProperty("gmtCreate")
  private Long gmtCreate;

  @JsonProperty("region")
  private String region;

  @JsonProperty("serviceSite")
  private String serviceSite;

  @JsonProperty("workspaceId")
  private String workspaceId;

  @JsonProperty("workspaceName")
  private String workspaceName;

  private Workspace() {}

  public String getApiHost() {
    return apiHost;
  }

  public Long getGmtCreate() {
    return gmtCreate;
  }

  public String getRegion() {
    return region;
  }

  public String getServiceSite() {
    return serviceSite;
  }

  public String getWorkspaceId() {
    return workspaceId;
  }

  public String getWorkspaceName() {
    return workspaceName;
  }
}
