// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.resource;

import com.alibaba.dashscope.ClientOptions;
import com.alibaba.dashscope.applications.agentstudio.AgentStudioConstants;
import com.alibaba.dashscope.applications.agentstudio.protocol.ConnectionOptions;
import com.alibaba.dashscope.config.ConfigResolver;
import com.alibaba.dashscope.shared.EnvNames;
import com.alibaba.dashscope.transport.HttpTransport;
import java.time.Duration;
import java.util.Collections;
import java.util.concurrent.TimeUnit;
import okhttp3.ConnectionPool;
import okhttp3.Dispatcher;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;

/**
 * Transport factory bridging the AgentStudio construction surface onto the 3.0 {@link
 * HttpTransport} (design §7: one shared transport stack).
 *
 * <p>Every transport derives from one process-wide legacy-tuned {@link OkHttpClient} — the same
 * pool/dispatcher/timeout knobs the forked 2.x stack used (connect 120s, write 60s, read 300s, pool
 * 32 idle connections for 300s, dispatcher 32/32, HTTP/1.1) — so behavior is unchanged while the
 * 3.0 auth/UA/retry/logging interceptors now run on every call. The module tag is {@code
 * agentstudio}; the 3.0 {@code UserAgentInterceptor} appends its generation marker, reproducing the
 * previous {@code x-dashscope-sdk-client: java-sdk/<version>/agentstudio3} header verbatim.
 *
 * <p>Requests are never auto-retried ({@code maxRetries(0)}), matching the fork's behavior.
 */
public final class AgentStudioTransports {
  private static final int DEFAULT_POOL_SIZE = 32;
  private static final int DEFAULT_IDLE_TIMEOUT_SECONDS = 300;
  private static final int DEFAULT_MAX_ASYNC_REQUESTS = 32;

  private static final OkHttpClient SHARED_CLIENT = legacyClient();

  private AgentStudioTransports() {}

  /**
   * Transport for the standalone resource constructors {@code (baseUrl, connectionOptions,
   * apiKey)}. Falls back to {@link AgentStudioConstants#defaultHttpBaseUrl()} when {@code baseUrl}
   * is null, mirroring the fork. {@code ConnectionOptions == null} means the legacy defaults.
   * Internal: mounted mode plumbing, not part of the stable surface.
   */
  public static HttpTransport forResource(String baseUrl, String apiKey, ConnectionOptions opts) {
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
    return new HttpTransport(ConfigResolver.resolve(builder.build()));
  }

  /**
   * Derive a transport sharing the parent client's pool (the {@code DashScopeClient} mount).
   * Internal: mounted mode plumbing, not part of the stable surface.
   */
  public static HttpTransport derive(
      HttpTransport parent, String baseUrl, String apiKey, Duration timeout) {
    ClientOptions.Builder builder =
        ClientOptions.builder().baseUrl(baseUrl).maxRetries(0).timeout(timeout);
    if (apiKey != null) {
      builder.apiKey(apiKey);
    }
    return parent.derive(ConfigResolver.resolve(builder.build()));
  }

  /**
   * Per-resource derived client, matching the fork's {@code getNewOkHttpClient}: custom timeouts
   * and proxy on top of the shared pool. The HttpTransport constructor re-asserts the read timeout
   * from the resolved config, which carries the same value.
   */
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
