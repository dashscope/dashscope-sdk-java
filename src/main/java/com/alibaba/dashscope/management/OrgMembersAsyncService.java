// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.management.types.ListOrganizationMembersParams;
import com.alibaba.dashscope.management.types.OrgMemberPage;
import com.alibaba.dashscope.resources.AsyncFutures;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** Async variant of {@link OrgMembersService}; pages bind async-only pagination. */
public final class OrgMembersAsyncService {
  private final OrgMembersService sync;
  private final Executor executor;

  public OrgMembersAsyncService(OrgMembersService sync, Executor executor) {
    this.sync = sync;
    this.executor = executor;
  }

  public CompletableFuture<OrgMemberPage> list() {
    return list(null, RequestOptions.NONE);
  }

  public CompletableFuture<OrgMemberPage> list(ListOrganizationMembersParams params) {
    return list(params, RequestOptions.NONE);
  }

  public CompletableFuture<OrgMemberPage> list(
      ListOrganizationMembersParams params, RequestOptions options) {
    ListOrganizationMembersParams p =
        params != null ? params : ListOrganizationMembersParams.builder().build();
    return AsyncFutures.supplyAsync(
        () ->
            sync.list(p, options)
                .bindAsyncPagination(
                    (no, size) -> list(p.toBuilder().pageNum(no).pageSize(size).build(), options),
                    p.getPageNum(),
                    p.getPageSize()),
        executor);
  }

  public CompletableFuture<ResponseEnvelope> listRaw(
      ListOrganizationMembersParams params, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.listRaw(params, options), executor);
  }
}
