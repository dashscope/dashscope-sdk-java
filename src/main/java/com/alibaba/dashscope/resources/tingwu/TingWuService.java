// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.tingwu;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.types.tingwu.TingWuRealtimeParams;

/**
 * {@code tingwu} resource: offline summarization as a long task ({@link #jobs()}) plus realtime
 * understanding over a ws duplex session ({@link #realtime}).
 */
public final class TingWuService {
  static final String PATH = "/services/aigc/multimodal-generation/generation";
  static final String MODULE = "multimodal";

  private final HttpTransport transport;
  private final TingWuJobsService jobs;

  public TingWuService(HttpTransport transport) {
    this.transport = transport;
    this.jobs = new TingWuJobsService(transport);
  }

  /** The offline-task handle: create/fetch/wait/cancel/list. */
  public TingWuJobsService jobs() {
    return jobs;
  }

  /** Realtime understanding; the SDK acquires an exclusive connection lease at {@code start()}. */
  public TingWuRealtimeSession realtime(TingWuRealtimeParams params) {
    return realtime(params, RequestOptions.NONE);
  }

  public TingWuRealtimeSession realtime(TingWuRealtimeParams params, RequestOptions options) {
    return new TingWuRealtimeSession(transport, transport.config().getWsBaseUrl(), params, options);
  }
}
