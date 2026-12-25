// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.responses;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.resources.AsyncFutures;
import com.alibaba.dashscope.types.common.AsyncCursorPage;
import com.alibaba.dashscope.types.common.CursorListParams;
import com.alibaba.dashscope.types.common.CursorPage;
import com.alibaba.dashscope.types.common.ResponseBase;
import com.alibaba.dashscope.types.responses.AsyncInputItemList;
import com.alibaba.dashscope.types.responses.InputItem;
import com.alibaba.dashscope.types.responses.InputItemList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** Async variant of {@link InputItemsService}; list pages carry an executor-backed fetcher. */
public final class InputItemsAsyncService {
  private final InputItemsService sync;
  private final Executor executor;

  public InputItemsAsyncService(InputItemsService sync, Executor executor) {
    this.sync = sync;
    this.executor = executor;
  }

  public CompletableFuture<AsyncInputItemList> list(String responseId) {
    return list(responseId, null, RequestOptions.NONE);
  }

  public CompletableFuture<AsyncInputItemList> list(String responseId, CursorListParams params) {
    return list(responseId, params, RequestOptions.NONE);
  }

  public CompletableFuture<AsyncInputItemList> list(
      String responseId, CursorListParams params, RequestOptions options) {
    CursorListParams p = params == null ? CursorListParams.builder().build() : params;
    return fetch(responseId, p, options);
  }

  private CompletableFuture<AsyncInputItemList> fetch(
      String responseId, CursorListParams params, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.list(responseId, params, options), executor)
        .thenApply(list -> toAsync(responseId, list, params, options));
  }

  private AsyncInputItemList toAsync(
      String responseId, InputItemList list, CursorListParams params, RequestOptions options) {
    CursorPage<InputItem> page = list.getPage();
    AsyncCursorPage<InputItem> async =
        new AsyncCursorPage<>(
            page.getData(),
            page.isHasMore(),
            page.getObject(),
            page.getFirstId(),
            page.getLastId(),
            cursor ->
                fetch(responseId, nextParams(params, cursor), options)
                    .thenApply(AsyncInputItemList::getPage),
            InputItem::getId);
    copyEnvelope(page, async);
    AsyncInputItemList out =
        new AsyncInputItemList(
            async,
            list.getId(),
            list.getModel(),
            list.getCreatedAt(),
            cursor -> fetch(responseId, nextParams(params, cursor), options));
    copyEnvelope(list, out);
    return out;
  }

  private static CursorListParams nextParams(CursorListParams params, String cursor) {
    return CursorListParams.builder()
        .after(cursor)
        .limit(params.getLimit())
        .order(params.getOrder())
        .build();
  }

  private static void copyEnvelope(ResponseBase from, ResponseBase to) {
    to.fillEnvelope(
        from.getRequestId(),
        from.getStatusCode(),
        from.getCode(),
        from.getMessage(),
        from.getHeaders());
  }
}
