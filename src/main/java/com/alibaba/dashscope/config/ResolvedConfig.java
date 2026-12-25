// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.config;

import com.alibaba.dashscope.transport.ws.WsCloseInfo;
import java.time.Duration;
import java.util.function.Consumer;
import okhttp3.OkHttpClient;

/** Fully-resolved client configuration, produced once per client by {@link ConfigResolver}. */
public final class ResolvedConfig {
  private final String apiKey;
  private final String baseUrl;
  private final boolean configuredBaseUrl;
  private final String wsBaseUrl;
  private final boolean wsBaseUrlExplicit;
  private final String workspace;
  private final String region;
  private final Duration timeout;
  private final int maxRetries;
  private final boolean raiseOnError;
  private final OkHttpClient httpClient;
  private final int maxRequests;
  private final int maxRequestsPerHost;
  private final int maxIdleConnections;
  private final Duration keepAlive;
  private final Duration wsPingInterval;
  private final String networkLoggingLevel;
  private final Consumer<WsCloseInfo> onClose;

  ResolvedConfig(
      String apiKey,
      String baseUrl,
      boolean configuredBaseUrl,
      String wsBaseUrl,
      boolean wsBaseUrlExplicit,
      String workspace,
      String region,
      Duration timeout,
      int maxRetries,
      boolean raiseOnError,
      OkHttpClient httpClient,
      int maxRequests,
      int maxRequestsPerHost,
      int maxIdleConnections,
      Duration keepAlive,
      Duration wsPingInterval,
      String networkLoggingLevel,
      Consumer<WsCloseInfo> onClose) {
    this.apiKey = apiKey;
    this.baseUrl = baseUrl;
    this.configuredBaseUrl = configuredBaseUrl;
    this.wsBaseUrl = wsBaseUrl;
    this.wsBaseUrlExplicit = wsBaseUrlExplicit;
    this.workspace = workspace;
    this.region = region;
    this.timeout = timeout;
    this.maxRetries = maxRetries;
    this.raiseOnError = raiseOnError;
    this.httpClient = httpClient;
    this.maxRequests = maxRequests;
    this.maxRequestsPerHost = maxRequestsPerHost;
    this.maxIdleConnections = maxIdleConnections;
    this.keepAlive = keepAlive;
    this.wsPingInterval = wsPingInterval;
    this.networkLoggingLevel = networkLoggingLevel;
    this.onClose = onClose;
  }

  /** Resolved API key; may be null (failure surfaces at request time as SdkException). */
  public String getApiKey() {
    return apiKey;
  }

  /** HTTP service root, e.g. {@code https://dashscope.aliyuncs.com/api/v1}. */
  public String getBaseUrl() {
    return baseUrl;
  }

  /** Whether the HTTP service root was explicitly configured rather than derived by the SDK. */
  public boolean isBaseUrlConfigured() {
    return configuredBaseUrl;
  }

  /** WebSocket service root, e.g. {@code wss://dashscope.aliyuncs.com/api-ws/v1/inference}. */
  public String getWsBaseUrl() {
    return wsBaseUrl;
  }

  /** true when wsBaseUrl came from an explicit builder/system-property/environment source. */
  public boolean isWsBaseUrlExplicit() {
    return wsBaseUrlExplicit;
  }

  public String getWorkspace() {
    return workspace;
  }

  public String getRegion() {
    return region;
  }

  /** Single-request timeout (design §3: one of the three timeout semantics). */
  public Duration getTimeout() {
    return timeout;
  }

  public int getMaxRetries() {
    return maxRetries;
  }

  /** true (default): failures raise DashScopeException; false: 2.x-style isError() returns. */
  public boolean isRaiseOnError() {
    return raiseOnError;
  }

  /** Externally injected OkHttpClient; null means the SDK builds and owns one. */
  public OkHttpClient getHttpClient() {
    return httpClient;
  }

  public int getMaxRequests() {
    return maxRequests;
  }

  /** Dispatcher cap on concurrent requests per host. */
  public int getMaxRequestsPerHost() {
    return maxRequestsPerHost;
  }

  /** Connection-pool cap on idle keep-alive connections. */
  public int getMaxIdleConnections() {
    return maxIdleConnections;
  }

  public Duration getKeepAlive() {
    return keepAlive;
  }

  /**
   * WebSocket ping interval (audio design §12#1). {@link Duration#ZERO} = off (aligned with
   * Python); behind NATs or proxies that silently drop idle connections, 20–30 s is recommended so
   * half-open connections are detected instead of hanging forever.
   */
  public Duration getWsPingInterval() {
    return wsPingInterval;
  }

  /**
   * Network logging level (2.x parity): one of NONE / BASIC / HEADERS / BODY, resolved from
   * DASHSCOPE_NETWORK_LOGGING_LEVEL; invalid values fall back to NONE.
   */
  public String getNetworkLoggingLevel() {
    return networkLoggingLevel;
  }

  public Consumer<WsCloseInfo> getOnClose() {
    return onClose;
  }
}
