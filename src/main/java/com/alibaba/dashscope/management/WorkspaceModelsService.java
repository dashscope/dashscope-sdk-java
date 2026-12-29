// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.management.types.ListModelsParams;
import com.alibaba.dashscope.management.types.ManagementModel;
import com.alibaba.dashscope.management.types.TokenPage;
import com.alibaba.dashscope.transport.ResponseEnvelope;

/** {@code workspaces().models()} — the management-plane model catalog (ListModels). */
public final class WorkspaceModelsService extends ManagementResource {
  public WorkspaceModelsService(ManagementTransport transport) {
    super(transport);
  }

  public TokenPage<ManagementModel> list() {
    return list(null, RequestOptions.NONE);
  }

  public TokenPage<ManagementModel> list(ListModelsParams params) {
    return list(params, RequestOptions.NONE);
  }

  /** List catalog models, paginated by {@code nextToken}; array filters ride as JSON strings. */
  public TokenPage<ManagementModel> list(ListModelsParams params, RequestOptions options) {
    ListModelsParams p = params != null ? params : ListModelsParams.builder().build();
    TokenPage<ManagementModel> page =
        tokenPage("ListModels", p.toParamMap(), ManagementModel.class, options);
    return page.bindPagination(token -> list(p.toBuilder().nextToken(token).build(), options));
  }

  /** The raw signed response envelope, without model parsing. */
  public ResponseEnvelope listRaw(ListModelsParams params, RequestOptions options) {
    ListModelsParams p = params != null ? params : ListModelsParams.builder().build();
    return request("ListModels", p.toParamMap(), options);
  }
}
