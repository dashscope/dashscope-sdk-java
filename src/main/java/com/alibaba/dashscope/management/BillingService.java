// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.management.types.BillingOverview;
import com.alibaba.dashscope.management.types.BillingTrend;
import com.alibaba.dashscope.management.types.GetBillingOverviewParams;
import com.alibaba.dashscope.management.types.GetBillingTrendParams;
import com.alibaba.dashscope.transport.ResponseEnvelope;

/** {@code billing()} resource: cost overview and trend. */
public final class BillingService extends ManagementResource {
  public BillingService(ManagementTransport transport) {
    super(transport);
  }

  public BillingOverview overview() {
    return overview(null, RequestOptions.NONE);
  }

  public BillingOverview overview(GetBillingOverviewParams params) {
    return overview(params, RequestOptions.NONE);
  }

  /** Cost overview for a billing month, optionally grouped TopN. */
  public BillingOverview overview(GetBillingOverviewParams params, RequestOptions options) {
    GetBillingOverviewParams p =
        params != null ? params : GetBillingOverviewParams.builder().build();
    ResponseEnvelope envelope = request("GetBillingOverview", p.toParamMap(), options);
    return ManagementParse.parseOne(BillingOverview.class, envelope, "data");
  }

  /** The raw signed response envelope, without model parsing. */
  public ResponseEnvelope overviewRaw(GetBillingOverviewParams params, RequestOptions options) {
    GetBillingOverviewParams p =
        params != null ? params : GetBillingOverviewParams.builder().build();
    return request("GetBillingOverview", p.toParamMap(), options);
  }

  public BillingTrend trend() {
    return trend(null, RequestOptions.NONE);
  }

  public BillingTrend trend(GetBillingTrendParams params) {
    return trend(params, RequestOptions.NONE);
  }

  /** Cost trend over time, optionally grouped and with history. */
  public BillingTrend trend(GetBillingTrendParams params, RequestOptions options) {
    GetBillingTrendParams p = params != null ? params : GetBillingTrendParams.builder().build();
    ResponseEnvelope envelope = request("GetBillingTrend", p.toParamMap(), options);
    return ManagementParse.parseOne(BillingTrend.class, envelope, "data");
  }

  /** The raw signed response envelope, without model parsing. */
  public ResponseEnvelope trendRaw(GetBillingTrendParams params, RequestOptions options) {
    GetBillingTrendParams p = params != null ? params : GetBillingTrendParams.builder().build();
    return request("GetBillingTrend", p.toParamMap(), options);
  }
}
