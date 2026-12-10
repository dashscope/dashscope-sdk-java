// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import com.alibaba.dashscope.types.common.ResponseBase;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.List;

/** TokenPlan account detail and its org memberships. */
public final class TokenPlanAccount extends ResponseBase {
  @JsonProperty("AccountId")
  private String accountId;

  @JsonProperty("AccountType")
  private String accountType;

  @JsonProperty("IsDeleted")
  private Boolean isDeleted;

  @JsonProperty("Name")
  private String name;

  @JsonProperty("AliyunUid")
  private String aliyunUid;

  @JsonProperty("Email")
  private String email;

  @JsonProperty("CreatedAt")
  private String createdAt;

  @JsonProperty("OrgMemberships")
  private List<OrgMembership> orgMemberships = new ArrayList<>();

  private TokenPlanAccount() {}

  public String getAccountId() {
    return accountId;
  }

  public String getAccountType() {
    return accountType;
  }

  public Boolean getIsDeleted() {
    return isDeleted;
  }

  public String getName() {
    return name;
  }

  public String getAliyunUid() {
    return aliyunUid;
  }

  public String getEmail() {
    return email;
  }

  public String getCreatedAt() {
    return createdAt;
  }

  public List<OrgMembership> getOrgMemberships() {
    return orgMemberships;
  }

  /** One org membership of a TokenPlan account (tokenplan wire names are PascalCase). */
  public static final class OrgMembership {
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
}
