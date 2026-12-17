// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.management.types.ListOrganizationMembersParams;
import com.alibaba.dashscope.management.types.OrgMemberPage;
import com.alibaba.dashscope.transport.ResponseEnvelope;

/**
 * {@code tokenPlan().members()} — organization members (ListOrganizationMembers). The item array
 * sits directly under {@code Data} with pagination at the root (the tokenplan "root array" page
 * shape); page defaults are 1/20.
 */
public final class OrgMembersService extends ManagementResource {
  public OrgMembersService(ManagementTransport transport) {
    super(transport);
  }

  public OrgMemberPage list() {
    return list(null, RequestOptions.NONE);
  }

  public OrgMemberPage list(ListOrganizationMembersParams params) {
    return list(params, RequestOptions.NONE);
  }

  /** List organization members, offset-paginated by {@code pageNum}/{@code pageSize}. */
  public OrgMemberPage list(ListOrganizationMembersParams params, RequestOptions options) {
    ListOrganizationMembersParams p =
        params != null ? params : ListOrganizationMembersParams.builder().build();
    ResponseEnvelope envelope = request("ListOrganizationMembers", p.toParamMap(), options);
    ManagementParse.PageSlice slice = ManagementParse.rootArrayPage(envelope.getBody());
    OrgMemberPage page =
        ManagementParse.parseOffsetPage(
            OrgMemberPage.class,
            envelope,
            "members",
            slice.items,
            slice.pageNo,
            slice.pageSize,
            slice.totalCount);
    return page.bindPagination(
        (no, size) -> list(p.toBuilder().pageNum(no).pageSize(size).build(), options),
        p.getPageNum(),
        p.getPageSize());
  }

  /** The raw signed response envelope, without model parsing. */
  public ResponseEnvelope listRaw(ListOrganizationMembersParams params, RequestOptions options) {
    ListOrganizationMembersParams p =
        params != null ? params : ListOrganizationMembersParams.builder().build();
    return request("ListOrganizationMembers", p.toParamMap(), options);
  }
}
