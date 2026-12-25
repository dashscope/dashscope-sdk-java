// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.audio;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.types.audio.TtsSessionParams;
import com.alibaba.dashscope.types.audio.TtsSynthesisResult;
import com.alibaba.dashscope.types.audio.TtsSynthesizeParams;
import com.alibaba.dashscope.types.common.ResponseStream;

/**
 * {@code audio.tts} resource: HTTP one-shot/streaming synthesis plus ws duplex sessions. HTTP paths
 * are routed by model name; use {@link #createSession} for WebSocket duplex synthesis (see {@link
 * AudioModelRouter}).
 */
public final class TtsService {
  private final HttpTransport transport;
  private final TtsHttpService http;

  public TtsService(HttpTransport transport) {
    this.transport = transport;
    this.http = new TtsHttpService(transport);
  }

  /** One-shot synthesis over HTTP SSE, preserving the 3.0.x byte-array API. */
  public byte[] synthesize(TtsSynthesizeParams params) {
    return http.synthesize(params);
  }

  public byte[] synthesize(TtsSynthesizeParams params, RequestOptions options) {
    return http.synthesize(params, options);
  }

  /** Explicit HTTP service, retained for callers compiled against 3.0.x. */
  public TtsHttpService http() {
    return http;
  }

  /**
   * One-shot synthesis over HTTP: {@link TtsSynthesisResult#getAudioData()} holds the
   * SSE-aggregated audio; when the service answers with a JSON body instead, the same result
   * carries {@link TtsSynthesisResult#getUrl()}. Held in memory as a whole; prefer stream for long
   * text.
   */
  public TtsSynthesisResult synthesizeResult(TtsSynthesizeParams params) {
    return http.synthesizeResult(params);
  }

  public TtsSynthesisResult synthesizeResult(TtsSynthesizeParams params, RequestOptions options) {
    return http.synthesizeResult(params, options);
  }

  /** Streaming synthesis over HTTP SSE. */
  public ResponseStream<byte[]> stream(TtsSynthesizeParams params) {
    return http.stream(params);
  }

  public ResponseStream<byte[]> stream(TtsSynthesizeParams params, RequestOptions options) {
    return http.stream(params, options);
  }

  /** ws duplex session; lazy — the SDK acquires an exclusive socket lease at {@code start()}. */
  public SynthesisSession createSession(TtsSessionParams params) {
    return createSession(params, RequestOptions.NONE);
  }

  public SynthesisSession createSession(TtsSessionParams params, RequestOptions options) {
    return new SynthesisSession(transport, transport.config().getWsBaseUrl(), params, options);
  }
}
