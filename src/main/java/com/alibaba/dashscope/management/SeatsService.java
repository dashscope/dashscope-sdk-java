// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.management.types.GetSubscriptionSeatDetailsParams;
import com.alibaba.dashscope.management.types.SeatPage;
import com.alibaba.dashscope.management.types.SeatStats;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import java.util.Collections;

/**
 * {@code tokenPlan().seats()} — subscription seat details (GetSubscriptionSeatDetails, the nested
 * {@code Data.Items} page shape) and organization member seat statistics.
 */
public final class SeatsService extends ManagementResource {
  public SeatsService(ManagementTransport transport) {
    super(transport);
  }

  public SeatPage list() {
    return list(null, RequestOptions.NONE);
  }

  public SeatPage list(GetSubscriptionSeatDetailsParams params) {
    return list(params, RequestOptions.NONE);
  }

  /**
   * List subscription seats, offset-paginated by {@code pageNo}/{@code pageSize} (defaults 1/20).
   */
  public SeatPage list(GetSubscriptionSeatDetailsParams params, RequestOptions options) {
    GetSubscriptionSeatDetailsParams p =
        params != null ? params : GetSubscriptionSeatDetailsParams.builder().build();
    ResponseEnvelope envelope = request("GetSubscriptionSeatDetails", p.toParamMap(), options);
    ManagementParse.PageSlice slice = ManagementParse.nestedPage(envelope.getBody());
    SeatPage page =
        ManagementParse.parseOffsetPage(
            SeatPage.class,
            envelope,
            "seats",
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
  public ResponseEnvelope listRaw(GetSubscriptionSeatDetailsParams params, RequestOptions options) {
    GetSubscriptionSeatDetailsParams p =
        params != null ? params : GetSubscriptionSeatDetailsParams.builder().build();
    return request("GetSubscriptionSeatDetails", p.toParamMap(), options);
  }

  public SeatStats stats() {
    return stats(RequestOptions.NONE);
  }

  /** Organization member seat statistics (a bare root DTO, no Data wrapper). */
  public SeatStats stats(RequestOptions options) {
    ResponseEnvelope envelope =
        request("GetOrganizationMemberSeatStats", Collections.emptyMap(), options);
    return ManagementParse.parseOne(SeatStats.class, envelope, null);
  }

  /** The raw signed response envelope, without model parsing. */
  public ResponseEnvelope statsRaw(RequestOptions options) {
    return request("GetOrganizationMemberSeatStats", Collections.emptyMap(), options);
  }
}
