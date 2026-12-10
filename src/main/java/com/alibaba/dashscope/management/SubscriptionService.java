// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.management.types.SubscriptionStats;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import java.util.Collections;

/** {@code tokenPlan().subscription()} — subscription seat totals and remaining credits. */
public final class SubscriptionService extends ManagementResource {
  public SubscriptionService(ManagementTransport transport) {
    super(transport);
  }

  public SubscriptionStats stats() {
    return stats(RequestOptions.NONE);
  }

  /** Subscription seat totals and remaining credits, by seat type (GetSubscriptionStats). */
  public SubscriptionStats stats(RequestOptions options) {
    ResponseEnvelope envelope = request("GetSubscriptionStats", Collections.emptyMap(), options);
    return ManagementParse.parseOne(SubscriptionStats.class, envelope, "Data");
  }

  /** The raw signed response envelope, without model parsing. */
  public ResponseEnvelope statsRaw(RequestOptions options) {
    return request("GetSubscriptionStats", Collections.emptyMap(), options);
  }
}
