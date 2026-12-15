// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.audio;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.resources.AsyncFutures;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * Async realtime surface: only the stateless WebRTC SDP exchange helper rides the executor; the
 * WebSocket session ({@code connect}) stays sync-only (ws duplex policy).
 */
public final class RealtimeAsyncService {
  private final RealtimeService sync;
  private final Executor executor;

  public RealtimeAsyncService(RealtimeService sync, Executor executor) {
    this.sync = sync;
    this.executor = executor;
  }

  public CompletableFuture<String> exchangeSdp(String model, String offerSdp) {
    return exchangeSdp(model, offerSdp, RequestOptions.NONE);
  }

  public CompletableFuture<String> exchangeSdp(
      String model, String offerSdp, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.exchangeSdp(model, offerSdp, options), executor);
  }
}
