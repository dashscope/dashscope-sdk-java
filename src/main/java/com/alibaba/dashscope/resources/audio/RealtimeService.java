// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.audio;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.shared.EnvNames;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.transport.RawResponse;
import com.alibaba.dashscope.types.audio.RealtimeParams;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import okhttp3.HttpUrl;

/**
 * {@code audio.realtime} resource (audio design §1.3): OpenAI-Realtime-style sessions on a
 * dedicated socket per session.
 *
 * <p>Endpoint resolution order: explicit {@link RealtimeParams#getUrl()} &gt; {@code
 * DASHSCOPE_WEBSOCKET_OMNI_BASE_URL} (2.x parity) &gt; derived from the resolved HTTP base url. The
 * generic ws base-url override does NOT apply to realtime (audio design §2). Since a session cannot
 * be pooled, prefer connecting slightly ahead of first use to hide the handshake latency.
 */
public final class RealtimeService {
  private static final String REALTIME_PATH = "/api-ws/v1/realtime";
  private static final String WEBRTC_SIGNALING_PATH = "/webrtc/realtime";

  private final HttpTransport transport;

  public RealtimeService(HttpTransport transport) {
    this.transport = transport;
  }

  /** Connects eagerly; the returned session is ready for {@code updateSession}. */
  public RealtimeSession connect(RealtimeParams params) {
    return connect(params, RequestOptions.NONE);
  }

  public RealtimeSession connect(RealtimeParams params, RequestOptions options) {
    if (params == null) {
      throw new IllegalArgumentException("params must not be null");
    }
    return new RealtimeSession(transport, resolveUrl(params), params, options);
  }

  /**
   * Server-side WebRTC signaling helper: forwards the Offer SDP to the realtime gateway and returns
   * the Answer SDP verbatim. The long-lived API key stays on this server; the browser never sees
   * it. This is a stateless HTTP exchange — RTC connection setup, media tracks and DataChannel
   * events remain the client SDK's responsibility.
   */
  public String exchangeSdp(String model, String offerSdp) {
    return exchangeSdp(model, offerSdp, RequestOptions.NONE);
  }

  public String exchangeSdp(String model, String offerSdp, RequestOptions options) {
    if (model == null || model.trim().isEmpty()) {
      throw new IllegalArgumentException("model must not be blank");
    }
    if (offerSdp == null || offerSdp.trim().isEmpty()) {
      throw new IllegalArgumentException("offerSdp must not be blank");
    }
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    // Percent-encode so reserved characters (#, &, ...) cannot corrupt the query string.
    String encodedModel;
    try {
      encodedModel = URLEncoder.encode(model, StandardCharsets.UTF_8.name());
    } catch (UnsupportedEncodingException e) {
      throw new IllegalStateException("UTF-8 encoding unavailable", e);
    }
    RawResponse raw =
        transport.executePostRaw(
            WEBRTC_SIGNALING_PATH + "?model=" + encodedModel,
            "application/sdp",
            offerSdp,
            "audio",
            opts);
    return new String(raw.getBody(), StandardCharsets.UTF_8);
  }

  private String resolveUrl(RealtimeParams params) {
    String explicit = params.getUrl();
    if (explicit == null || explicit.isEmpty()) {
      explicit = System.getenv(EnvNames.DASHSCOPE_WEBSOCKET_OMNI_BASE_URL);
    }
    if (explicit != null && !explicit.isEmpty()) {
      return withModelQuery(explicit, params.getModel());
    }
    return deriveRealtimeUrl(transport.config().getBaseUrl(), params.getModel());
  }

  /** 2.x parity: the model rides on the query string. */
  private static String withModelQuery(String url, String model) {
    if (url.contains("model=")) {
      return url;
    }
    return url + (url.contains("?") ? "&" : "?") + "model=" + model;
  }

  /**
   * Derives the realtime endpoint from the resolved HTTP base url: scheme swap (https→wss/http→ws),
   * path replaced with {@code /api-ws/v1/realtime}, model on the query.
   */
  static String deriveRealtimeUrl(String httpBaseUrl, String model) {
    HttpUrl parsed = HttpUrl.parse(httpBaseUrl);
    if (parsed == null) {
      throw new IllegalArgumentException("invalid base url: " + httpBaseUrl);
    }
    String url =
        parsed
            .newBuilder()
            .encodedPath(REALTIME_PATH)
            .addQueryParameter("model", model)
            .build()
            .toString();
    if (url.startsWith("https:")) {
      return "wss:" + url.substring("https:".length());
    }
    if (url.startsWith("http:")) {
      return "ws:" + url.substring("http:".length());
    }
    return url;
  }
}
