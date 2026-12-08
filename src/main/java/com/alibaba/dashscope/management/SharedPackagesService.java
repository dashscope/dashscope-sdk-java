// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.management.types.ListSubscriptionSharedPackagesParams;
import com.alibaba.dashscope.management.types.SharedPackagePage;
import com.alibaba.dashscope.transport.ResponseEnvelope;

/**
 * {@code tokenPlan().sharedPackages()} — shared token packages (ListSubscriptionSharedPackages, the
 * nested {@code Data.Items} page shape); page defaults are 1/20.
 */
public final class SharedPackagesService extends ManagementResource {
  public SharedPackagesService(ManagementTransport transport) {
    super(transport);
  }

  public SharedPackagePage list() {
    return list(null, RequestOptions.NONE);
  }

  public SharedPackagePage list(ListSubscriptionSharedPackagesParams params) {
    return list(params, RequestOptions.NONE);
  }

  /** List shared packages, offset-paginated by {@code pageNo}/{@code pageSize}. */
  public SharedPackagePage list(
      ListSubscriptionSharedPackagesParams params, RequestOptions options) {
    ListSubscriptionSharedPackagesParams p =
        params != null ? params : ListSubscriptionSharedPackagesParams.builder().build();
    ResponseEnvelope envelope = request("ListSubscriptionSharedPackages", p.toParamMap(), options);
    ManagementParse.PageSlice slice = ManagementParse.nestedPage(envelope.getBody());
    SharedPackagePage page =
        ManagementParse.parseOffsetPage(
            SharedPackagePage.class,
            envelope,
            "packages",
            slice.items,
            slice.pageNo,
            slice.pageSize,
            slice.totalCount);
    return page.bindPagination(
        (no, size) -> list(p.toBuilder().pageNo(no).pageSize(size).build(), options),
        p.getPageNo(),
        p.getPageSize());
  }

  /** The raw signed response envelope, without model parsing. */
  public ResponseEnvelope listRaw(
      ListSubscriptionSharedPackagesParams params, RequestOptions options) {
    ListSubscriptionSharedPackagesParams p =
        params != null ? params : ListSubscriptionSharedPackagesParams.builder().build();
    return request("ListSubscriptionSharedPackages", p.toParamMap(), options);
  }
}
