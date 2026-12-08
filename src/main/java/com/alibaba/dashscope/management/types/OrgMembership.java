// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import com.fasterxml.jackson.annotation.JsonProperty;

/** One org membership of a TokenPlan account (tokenplan wire names are PascalCase). */
public final class OrgMembership {
  @JsonProperty("OrgId")
  private String orgId;

  @JsonProperty("MemberStatus")
  private String memberStatus;

  @JsonProperty("RoleId")
  private String roleId;

  @JsonProperty("RoleCode")
  private String roleCode;

  @JsonProperty("Workspaces")
  private Object workspaces;

  private OrgMembership() {}

  public String getOrgId() {
    return orgId;
  }

  public String getMemberStatus() {
    return memberStatus;
  }

  public String getRoleId() {
    return roleId;
  }

  public String getRoleCode() {
    return roleCode;
  }

  public Object getWorkspaces() {
    return workspaces;
  }
}
