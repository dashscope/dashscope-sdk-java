// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.audio;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.types.audio.QwenLiveParams;
import java.util.Locale;
import okhttp3.HttpUrl;

/**
 * {@code audio.live} resource: Qwen Live spoken-dialog sessions (2.x {@code audio.live} parity) on
 * the workspace-scoped MaaS realtime endpoint.
 *
 * <p>Endpoint resolution order: explicit {@link QwenLiveParams#getUrl()} &gt; an explicitly
 * configured client {@code wsBaseUrl}, used as-is (path kept, model query added) &gt; the
 * workspace-derived default {@code
 * wss://{workspaceId}.{region}.maas.aliyuncs.com/api-ws/v1/realtime} (workspace from params, then
 * request options, then client config). With neither a workspace nor an explicit {@code wsBaseUrl}
 * creation fails fast. The connection model rides on the query string; http(s) urls are mapped to
 * ws(s). A session owns a dedicated socket and does not reconnect: close it and connect a new one.
 */
public final class QwenLiveService {
  private static final String PLACEHOLDER = "{workspaceId}";

  private final HttpTransport transport;

  public QwenLiveService(HttpTransport transport) {
    this.transport = transport;
  }

  /** Connects eagerly; the returned session has completed the websocket handshake. */
  public QwenLiveSession connect(QwenLiveParams params) {
    return connect(params, RequestOptions.NONE);
  }

  public QwenLiveSession connect(QwenLiveParams params, RequestOptions options) {
    QwenLiveSession session = createSession(params, options);
    session.connect();
    return session;
  }

  /** Creates a session without opening a socket; register a listener before connecting. */
  public QwenLiveSession createSession(QwenLiveParams params) {
    return createSession(params, RequestOptions.NONE);
  }

  public QwenLiveSession createSession(QwenLiveParams params, RequestOptions options) {
    if (params == null) {
      throw new IllegalArgumentException("params must not be null");
    }
    RequestOptions effective = options == null ? RequestOptions.NONE : options;
    return new QwenLiveSession(transport, resolveUrl(params, effective), params, effective);
  }

  private String resolveUrl(QwenLiveParams params, RequestOptions options) {
    String workspaceId = params.getWorkspaceId();
    if (isBlank(workspaceId)) {
      workspaceId = options.getWorkspace();
    }
    if (isBlank(workspaceId)) {
      workspaceId = transport.config().getWorkspace();
    }
    String explicit = params.getUrl();
    if (!isBlank(explicit)) {
      return resolveUrl(explicit, null, workspaceId, params.getModel());
    }
    if (transport.config().isWsBaseUrlExplicit()) {
      // A user-set wsBaseUrl is a complete endpoint: keep its path, only add the model query.
      return resolveUrl(transport.config().getWsBaseUrl(), null, workspaceId, params.getModel());
    }
    String wsBase;
    if (!isBlank(transport.config().getWorkspace())) {
      wsBase = transport.config().getWsBaseUrl();
    } else if (!isBlank(workspaceId)) {
      wsBase =
          String.format(
              "wss://%s.%s.maas.aliyuncs.com/api-ws/v1/inference",
              workspaceId, transport.config().getRegion());
    } else {
      throw new IllegalArgumentException(
          "Qwen Live requires a workspace (params, request options, or client config) "
              + "or an explicit wsBaseUrl");
    }
    String httpBase =
        wsBase.startsWith("wss://")
            ? "https://" + wsBase.substring("wss://".length())
            : wsBase.startsWith("ws://") ? "http://" + wsBase.substring("ws://".length()) : wsBase;
    return RealtimeService.deriveRealtimeUrl(httpBase, params.getModel());
  }

  static String resolveUrl(String explicit, String template, String workspaceId, String model) {
    String raw = isBlank(explicit) ? template : explicit;
    if (raw.contains(PLACEHOLDER) || raw.contains("{WorkspaceId}")) {
      if (isBlank(workspaceId)) {
        throw new IllegalArgumentException(
            "workspaceId is required by the Qwen Live websocket url template: " + raw);
      }
      raw = raw.replace(PLACEHOLDER, workspaceId).replace("{WorkspaceId}", workspaceId);
    }
    if (raw.contains("{")) {
      throw new IllegalArgumentException("unresolved placeholder in Qwen Live url: " + raw);
    }
    boolean secure;
    String parsable;
    String lower = raw.toLowerCase(Locale.ROOT);
    if (lower.startsWith("wss://")) {
      secure = true;
      parsable = "https://" + raw.substring("wss://".length());
    } else if (lower.startsWith("ws://")) {
      secure = false;
      parsable = "http://" + raw.substring("ws://".length());
    } else if (lower.startsWith("https://")) {
      secure = true;
      parsable = raw;
    } else if (lower.startsWith("http://")) {
      secure = false;
      parsable = raw;
    } else {
      throw new IllegalArgumentException("invalid Qwen Live websocket url: " + raw);
    }
    HttpUrl parsed = HttpUrl.parse(parsable);
    if (parsed == null) {
      throw new IllegalArgumentException("invalid Qwen Live websocket url: " + raw);
    }
    HttpUrl.Builder builder = parsed.newBuilder();
    if (parsed.queryParameter("model") == null) {
      builder.setQueryParameter("model", model);
    }
    String built = builder.build().toString();
    return secure
        ? "wss://" + built.substring("https://".length())
        : "ws://" + built.substring("http://".length());
  }

  private static boolean isBlank(String value) {
    return value == null || value.trim().isEmpty();
  }
}
