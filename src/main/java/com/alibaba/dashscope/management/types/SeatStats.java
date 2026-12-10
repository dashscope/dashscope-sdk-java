// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import com.alibaba.dashscope.types.common.ResponseBase;
import com.fasterxml.jackson.annotation.JsonProperty;

/** Organization member seat statistics (a bare root DTO — no {@code Data} wrapper). */
public final class SeatStats extends ResponseBase {
  @JsonProperty("OrgId")
  private String orgId;

  @JsonProperty("TotalMemberCount")
  private Integer totalMemberCount;

  @JsonProperty("OwnerRoleUserCount")
  private Integer ownerRoleUserCount;

  @JsonProperty("AdminRoleUserCount")
  private Integer adminRoleUserCount;

  @JsonProperty("MemberRoleUserCount")
  private Integer memberRoleUserCount;

  @JsonProperty("SeatedMemberCount")
  private Integer seatedMemberCount;

  @JsonProperty("UnseatedMemberCount")
  private Integer unseatedMemberCount;

  private SeatStats() {}

  public String getOrgId() {
    return orgId;
  }

  public Integer getTotalMemberCount() {
    return totalMemberCount;
  }

  public Integer getOwnerRoleUserCount() {
    return ownerRoleUserCount;
  }

  public Integer getAdminRoleUserCount() {
    return adminRoleUserCount;
  }

  public Integer getMemberRoleUserCount() {
    return memberRoleUserCount;
  }

  public Integer getSeatedMemberCount() {
    return seatedMemberCount;
  }

  public Integer getUnseatedMemberCount() {
    return unseatedMemberCount;
  }
}
