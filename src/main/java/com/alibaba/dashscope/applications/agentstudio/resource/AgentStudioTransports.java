// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.resource;

import com.alibaba.dashscope.ClientOptions;
import com.alibaba.dashscope.applications.agentstudio.AgentStudioConstants;
import com.alibaba.dashscope.applications.agentstudio.protocol.ConnectionOptions;
import com.alibaba.dashscope.config.ConfigResolver;
import com.alibaba.dashscope.shared.EnvNames;
import com.alibaba.dashscope.transport.AgentStudioTransport;
import com.alibaba.dashscope.transport.HttpTransport;
import java.time.Duration;
import java.util.Collections;
import java.util.concurrent.TimeUnit;
import okhttp3.ConnectionPool;
import okhttp3.Dispatcher;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;

/**
 * Bridges the AgentStudio construction surface onto the 3.0 {@link HttpTransport}. Every transport
 * derives from one process-wide legacy-tuned {@link OkHttpClient} (connect 120s, write 60s, read
 * 300s, pool 32, dispatcher 32/32, HTTP/1.1) and never auto-retries, matching the fork's behavior.
 */
public final class AgentStudioTransports {
  private static final int DEFAULT_POOL_SIZE = 32;
  private static final int DEFAULT_IDLE_TIMEOUT_SECONDS = 300;
  private static final int DEFAULT_MAX_ASYNC_REQUESTS = 32;

  private static final OkHttpClient SHARED_CLIENT = legacyClient();

  private AgentStudioTransports() {}

  /**
   * Transport for the standalone resource constructors {@code (baseUrl, connectionOptions,
   * apiKey)}. Null {@code baseUrl} falls back to {@link AgentStudioConstants#defaultHttpBaseUrl()};
   * null {@code ConnectionOptions} means the legacy defaults. Internal, not part of the stable
   * surface.
   */
  public static AgentStudioTransport forResource(
      String baseUrl, String apiKey, ConnectionOptions opts) {
    ConnectionOptions co = opts != null ? opts : ConnectionOptions.builder().build();
    String url =
        (baseUrl != null && !baseUrl.isEmpty())
            ? baseUrl
            : AgentStudioConstants.defaultHttpBaseUrl();
    ClientOptions.Builder builder =
        ClientOptions.builder()
            .baseUrl(url)
            .maxRetries(0)
            .timeout(co.getReadTimeout())
            .httpClient(derivedClient(co));
    if (apiKey != null) {
      builder.apiKey(apiKey);
    }
    return new AgentStudioTransport(new HttpTransport(ConfigResolver.resolve(builder.build())));
  }

  /** Derives a transport sharing the parent client's pool. Internal, not stable surface. */
  public static AgentStudioTransport derive(
      HttpTransport parent, String baseUrl, String apiKey, Duration timeout) {
    ClientOptions.Builder builder =
        ClientOptions.builder()
            .baseUrl(baseUrl)
            .maxRetries(0)
            .timeout(timeout)
            // Forward the parent's resolved workspace so mounted requests carry the same
            // X-DashScope-WorkSpace header as the parent's other resources.
            .workspace(parent.config().getWorkspace());
    if (apiKey != null) {
      builder.apiKey(apiKey);
    }
    return new AgentStudioTransport(parent.derive(ConfigResolver.resolve(builder.build())));
  }

  // The legacy standalone binary and SSE paths use the AgentStudio URL override; ordinary
  // CRUD uses the general HTTP root. Without an override only file transfers require a workspace.
  static String specialRoot(boolean file) {
    String url = System.getenv(AgentStudioConstants.ENV_BASE_URL);
    if (url == null || url.isEmpty()) url = System.getenv(AgentStudioConstants.ENV_BASE_URL_ALT);
    if (url == null || url.isEmpty())
      url =
          file
              ? AgentStudioConstants.resolveBaseUrl(null, null)
              : AgentStudioConstants.defaultHttpBaseUrl();
    return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
  }

  /** Per-resource client: custom timeouts and proxy on top of the shared pool. */
  private static OkHttpClient derivedClient(ConnectionOptions co) {
    OkHttpClient.Builder builder =
        SHARED_CLIENT
            .newBuilder()
            .connectTimeout(co.getConnectTimeout())
            .writeTimeout(co.getWriteTimeout())
            .readTimeout(co.getReadTimeout());
    if (co.getProxy() != null) {
      builder.proxy(co.getProxy());
    }
    if (co.getProxyAuthenticator() != null) {
      builder.proxyAuthenticator(co.getProxyAuthenticator());
    }
    return builder.build();
  }

  private static OkHttpClient legacyClient() {
    Dispatcher dispatcher = new Dispatcher();
    dispatcher.setMaxRequests(
        envInt("DASHSCOPE_MAXIMUM_ASYNC_REQUESTS", DEFAULT_MAX_ASYNC_REQUESTS));
    dispatcher.setMaxRequestsPerHost(
        envInt("DASHSCOPE_MAXIMUM_ASYNC_REQUESTS_PER_HOST", DEFAULT_MAX_ASYNC_REQUESTS));
    return new OkHttpClient.Builder()
        .connectTimeout(Duration.ofSeconds(120))
        .readTimeout(Duration.ofSeconds(300))
        .writeTimeout(Duration.ofSeconds(60))
        .dispatcher(dispatcher)
        .protocols(Collections.singletonList(Protocol.HTTP_1_1))
        .connectionPool(
            new ConnectionPool(
                envInt(EnvNames.DASHSCOPE_CONNECTION_POOL_SIZE, DEFAULT_POOL_SIZE),
                envInt(EnvNames.DASHSCOPE_CONNECTION_IDLE_TIME, DEFAULT_IDLE_TIMEOUT_SECONDS),
                TimeUnit.SECONDS))
        .build();
  }

  private static int envInt(String name, int fallback) {
    try {
      return Integer.parseInt(System.getenv(name));
    } catch (NumberFormatException e) {
      return fallback;
    }
  }
}
