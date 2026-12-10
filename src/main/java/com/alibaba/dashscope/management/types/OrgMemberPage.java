// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.List;

/** One page of organization members ({@code ListOrganizationMembers}). */
public final class OrgMemberPage extends OffsetPage<OrgMember, OrgMemberPage> {
  @JsonProperty("members")
  private List<OrgMember> members = new ArrayList<>();

  private OrgMemberPage() {}

  public List<OrgMember> getMembers() {
    return members;
  }

  @Override
  public List<OrgMember> getItems() {
    return members;
  }
}
