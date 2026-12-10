// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.management.types.ListModelLimitsParams;
import com.alibaba.dashscope.management.types.ModelLimit;
import com.alibaba.dashscope.management.types.TokenPage;
import com.alibaba.dashscope.transport.ResponseEnvelope;

/** {@code workspaces().limits()} — per-workspace model rate limits (ListModelLimits). */
public final class ModelLimitsService extends ManagementResource {
  public ModelLimitsService(ManagementTransport transport) {
    super(transport);
  }

  public TokenPage<ModelLimit> list() {
    return list(null, RequestOptions.NONE);
  }

  public TokenPage<ModelLimit> list(ListModelLimitsParams params) {
    return list(params, RequestOptions.NONE);
  }

  /** List model rate limits, paginated by {@code nextToken}. */
  public TokenPage<ModelLimit> list(ListModelLimitsParams params, RequestOptions options) {
    ListModelLimitsParams p = params != null ? params : ListModelLimitsParams.builder().build();
    TokenPage<ModelLimit> page =
        tokenPage("ListModelLimits", p.toParamMap(), ModelLimit.class, options);
    return page.bindPagination(token -> list(p.toBuilder().nextToken(token).build(), options));
  }

  /** The raw signed response envelope, without model parsing. */
  public ResponseEnvelope listRaw(ListModelLimitsParams params, RequestOptions options) {
    ListModelLimitsParams p = params != null ? params : ListModelLimitsParams.builder().build();
    return request("ListModelLimits", p.toParamMap(), options);
  }
}
