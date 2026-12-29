// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.management.types.TokenPlanAccount;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import java.util.Collections;

/** {@code tokenPlan().account()} — account detail and org memberships. */
public final class TokenPlanAccountService extends ManagementResource {
  public TokenPlanAccountService(ManagementTransport transport) {
    super(transport);
  }

  public TokenPlanAccount get() {
    return get(RequestOptions.NONE);
  }

  /** The TokenPlan account detail and its org memberships (GetTokenPlanAccountDetail). */
  public TokenPlanAccount get(RequestOptions options) {
    ResponseEnvelope envelope =
        request("GetTokenPlanAccountDetail", Collections.emptyMap(), options);
    return ManagementParse.parseOne(TokenPlanAccount.class, envelope, "Data");
  }

  /** The raw signed response envelope, without model parsing. */
  public ResponseEnvelope getRaw(RequestOptions options) {
    return request("GetTokenPlanAccountDetail", Collections.emptyMap(), options);
  }
}
