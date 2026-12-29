// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.management.types.ListModelPermissionsParams;
import com.alibaba.dashscope.management.types.ModelPermission;
import com.alibaba.dashscope.management.types.TokenPage;
import com.alibaba.dashscope.transport.ResponseEnvelope;

/**
 * {@code workspaces().permissions()} — per-workspace model permissions (ListModelPermissions).
 * {@code workspaceId} is required; the registry rejects a call without it.
 */
public final class ModelPermissionsService extends ManagementResource {
  public ModelPermissionsService(ManagementTransport transport) {
    super(transport);
  }

  public TokenPage<ModelPermission> list(ListModelPermissionsParams params) {
    return list(params, RequestOptions.NONE);
  }

  /** List model permissions for a workspace, paginated by {@code nextToken}. */
  public TokenPage<ModelPermission> list(
      ListModelPermissionsParams params, RequestOptions options) {
    ListModelPermissionsParams p =
        params != null ? params : ListModelPermissionsParams.builder().build();
    TokenPage<ModelPermission> page =
        tokenPage("ListModelPermissions", p.toParamMap(), ModelPermission.class, options);
    return page.bindPagination(token -> list(p.toBuilder().nextToken(token).build(), options));
  }

  /** The raw signed response envelope, without model parsing. */
  public ResponseEnvelope listRaw(ListModelPermissionsParams params, RequestOptions options) {
    ListModelPermissionsParams p =
        params != null ? params : ListModelPermissionsParams.builder().build();
    return request("ListModelPermissions", p.toParamMap(), options);
  }
}
