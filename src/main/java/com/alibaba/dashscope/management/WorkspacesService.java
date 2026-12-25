// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.management.types.ListWorkspacesParams;
import com.alibaba.dashscope.management.types.TokenPage;
import com.alibaba.dashscope.management.types.Workspace;
import com.alibaba.dashscope.transport.ResponseEnvelope;

/**
 * {@code workspaces()} resource: list business spaces, plus the model catalog / limits /
 * permissions sub-resources scoped to the same management plane.
 */
public final class WorkspacesService extends ManagementResource {
  private final WorkspaceModelsService models;
  private final ModelLimitsService limits;
  private final ModelPermissionsService permissions;

  public WorkspacesService(ManagementTransport transport) {
    super(transport);
    this.models = new WorkspaceModelsService(transport);
    this.limits = new ModelLimitsService(transport);
    this.permissions = new ModelPermissionsService(transport);
  }

  /** Model catalog visible to the credential (ListModels). */
  public WorkspaceModelsService models() {
    return models;
  }

  /** Per-workspace model rate limits (ListModelLimits). */
  public ModelLimitsService limits() {
    return limits;
  }

  /** Per-workspace model permissions (ListModelPermissions). */
  public ModelPermissionsService permissions() {
    return permissions;
  }

  public TokenPage<Workspace> list() {
    return list(null, RequestOptions.NONE);
  }

  public TokenPage<Workspace> list(ListWorkspacesParams params) {
    return list(params, RequestOptions.NONE);
  }

  /** List business spaces, paginated by {@code nextToken}. */
  public TokenPage<Workspace> list(ListWorkspacesParams params, RequestOptions options) {
    ListWorkspacesParams p = params != null ? params : ListWorkspacesParams.builder().build();
    TokenPage<Workspace> page =
        tokenPage("ListWorkspaces", p.toParamMap(), Workspace.class, options);
    return page.bindPagination(token -> list(p.toBuilder().nextToken(token).build(), options));
  }

  /** The raw signed response envelope, without model parsing. */
  public ResponseEnvelope listRaw(ListWorkspacesParams params, RequestOptions options) {
    ListWorkspacesParams p = params != null ? params : ListWorkspacesParams.builder().build();
    return request("ListWorkspaces", p.toParamMap(), options);
  }
}
