/*
 * Copyright (c) 2026 Alibaba Group and its affiliates
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.alibaba.dashscope.applications.cmaas;

import com.alibaba.dashscope.ClientOptions;
import com.alibaba.dashscope.applications.cmaas.model.TransparencyLogConfig;
import com.alibaba.dashscope.config.ConfigResolver;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;

/** Configures a {@link Client} (port of {@code sdk.Options}). */
public class Options {

  private String endpoint;
  private String baseUrl;
  private String workspace;
  private String region;
  private String apiKey;
  private String model;
  private boolean reuseSession;
  private Duration pubKeyCacheTtl;

  private Map<String, List<String>> gatewayExtraHeaders;

  private List<TransparencyLogConfig> transparencyLogs = new ArrayList<>();

  private String transparencyReportDir;

  /**
   * When true (the default), persist only reusable TEE materials under {@code
   * attestation-materials/}, without creating or appending per-request JSONL records. Set to false
   * for full request reports.
   */
  private boolean noPromptInTransparencyReport = true;

  private boolean disableTransparencyReport;

  /**
   * PCCS (Provisioning Certificate Caching Service) base URL used to fetch TDX quote collateral
   * (PCK certs, TCB info, QE identity, CRLs) during attestation verification. Resolution order:
   * this option > {@code PCCS_URL} environment variable > the default public PCCS. Host-local
   * config files (e.g. /etc/sgx_default_qcnl.conf) are never read.
   */
  private String pccsUrl;

  /**
   * HTTP transport used for this client's gateway and PCCS traffic, e.g. to supply a corporate
   * proxy or a custom TLS trust store. The SDK derives its own per-request clients from this
   * baseline and keeps layering its own timeouts and retry policy on top. When unset, all clients
   * without an override share the SDK default client (and its connection pool).
   */
  private OkHttpClient httpClient;

  /**
   * Tolerate TDX attestation / transparency-log verification failures and continue with an
   * unverified server (a {@code [SECURITY][WARN]} is emitted through the configured logger).
   * Defaults to {@code false}: any verification failure aborts key negotiation. Set to {@code true}
   * only for early-adopter environments that must stay available while attestation infrastructure
   * is being stabilized.
   */
  private boolean allowAttestationFallback = false;

  private int sessionsPerModel;
  private Duration sessionTtl;
  private int shortSessionShards;
  private int affinityLongRequestTokens;
  private int affinityHashWindowTokens;

  public String getEndpoint() {
    return endpoint;
  }

  public Options setEndpoint(String endpoint) {
    this.endpoint = endpoint;
    return this;
  }

  public String getBaseUrl() {
    return baseUrl;
  }

  public Options setBaseUrl(String baseUrl) {
    this.baseUrl = baseUrl;
    return this;
  }

  public String getWorkspace() {
    return workspace;
  }

  public Options setWorkspace(String workspace) {
    this.workspace = workspace;
    return this;
  }

  public String getRegion() {
    return region;
  }

  public Options setRegion(String region) {
    this.region = region;
    return this;
  }

  String resolveEndpoint() {
    if (endpoint != null && !endpoint.isEmpty()) {
      return endpoint;
    }
    String resolvedBaseUrl =
        ConfigResolver.resolve(
                ClientOptions.builder()
                    .apiKey(apiKey)
                    .baseUrl(baseUrl)
                    .workspace(workspace)
                    .region(region)
                    .build())
            .getBaseUrl();
    // A caller-supplied baseUrl is used verbatim: the shared ConfigResolver trims a trailing
    // slash from the whole string, which would also eat the last character of a query value
    // such as "...?next=/". Path normalization below still happens on the parsed URL.
    if (baseUrl != null && !baseUrl.isEmpty()) {
      resolvedBaseUrl = baseUrl;
    }
    HttpUrl url = HttpUrl.parse(resolvedBaseUrl);
    if (url == null) {
      throw new ValidationException("baseUrl must be an absolute HTTP(S) URL");
    }
    // v3 baseUrl ends at /api/v1; ModelRoute expects the /services prefix.
    String path = url.encodedPath();
    while (path.endsWith("/")) {
      path = path.substring(0, path.length() - 1);
    }
    return url.newBuilder()
        .encodedPath(path.endsWith("/services") ? path : path + "/services")
        .build()
        .toString();
  }

  public String getApiKey() {
    return apiKey;
  }

  public Options setApiKey(String apiKey) {
    this.apiKey = apiKey;
    return this;
  }

  public String getModel() {
    return model;
  }

  public Options setModel(String model) {
    this.model = model;
    return this;
  }

  public boolean isReuseSession() {
    return reuseSession;
  }

  /**
   * Reserved for the WebSocket transport's session reuse. The Java SDK currently supports HTTP(S)
   * endpoints only, so this option is accepted for parity with the Go SDK but has no effect.
   */
  public Options setReuseSession(boolean reuseSession) {
    this.reuseSession = reuseSession;
    return this;
  }

  public Duration getPubKeyCacheTtl() {
    return pubKeyCacheTtl;
  }

  public Options setPubKeyCacheTtl(Duration pubKeyCacheTtl) {
    this.pubKeyCacheTtl = pubKeyCacheTtl;
    return this;
  }

  /**
   * Extra HTTP headers sent on every gateway request (keyed by header name, values in order).
   * Header names are matched case-insensitively.
   */
  public Map<String, List<String>> getGatewayExtraHeaders() {
    return gatewayExtraHeaders;
  }

  public Options setGatewayExtraHeaders(Map<String, List<String>> gatewayExtraHeaders) {
    this.gatewayExtraHeaders = gatewayExtraHeaders;
    return this;
  }

  /** Adds one gateway extra header value (multi-value friendly). */
  public Options addGatewayExtraHeader(String name, String value) {
    if (gatewayExtraHeaders == null) {
      gatewayExtraHeaders = new LinkedHashMap<>();
    }
    gatewayExtraHeaders.computeIfAbsent(name, k -> new ArrayList<>()).add(value);
    return this;
  }

  public List<TransparencyLogConfig> getTransparencyLogs() {
    return transparencyLogs;
  }

  public Options setTransparencyLogs(List<TransparencyLogConfig> transparencyLogs) {
    this.transparencyLogs = transparencyLogs == null ? new ArrayList<>() : transparencyLogs;
    return this;
  }

  public String getTransparencyReportDir() {
    return transparencyReportDir;
  }

  public Options setTransparencyReportDir(String transparencyReportDir) {
    this.transparencyReportDir = transparencyReportDir;
    return this;
  }

  public boolean isNoPromptInTransparencyReport() {
    return noPromptInTransparencyReport;
  }

  public Options setNoPromptInTransparencyReport(boolean noPromptInTransparencyReport) {
    this.noPromptInTransparencyReport = noPromptInTransparencyReport;
    return this;
  }

  public boolean isDisableTransparencyReport() {
    return disableTransparencyReport;
  }

  public Options setDisableTransparencyReport(boolean disableTransparencyReport) {
    this.disableTransparencyReport = disableTransparencyReport;
    return this;
  }

  public String getPccsUrl() {
    return pccsUrl;
  }

  public Options setPccsUrl(String pccsUrl) {
    this.pccsUrl = pccsUrl;
    return this;
  }

  public OkHttpClient getHttpClient() {
    return httpClient;
  }

  /** Overrides the HTTP transport for this client's gateway and PCCS requests. */
  public Options setHttpClient(OkHttpClient httpClient) {
    this.httpClient = httpClient;
    return this;
  }

  public boolean isAllowAttestationFallback() {
    return allowAttestationFallback;
  }

  public Options setAllowAttestationFallback(boolean allowAttestationFallback) {
    this.allowAttestationFallback = allowAttestationFallback;
    return this;
  }

  // ------------------------------------------------------------------
  // Session pool tuning (advanced; sensible defaults built in)
  // ------------------------------------------------------------------

  public int getSessionsPerModel() {
    return sessionsPerModel;
  }

  /** Max cached sessions per model (LRU eviction beyond that). Default 8192. */
  public Options setSessionsPerModel(int sessionsPerModel) {
    this.sessionsPerModel = sessionsPerModel;
    return this;
  }

  public Duration getSessionTtl() {
    return sessionTtl;
  }

  /** Sliding TTL after which a cached session is re-negotiated. Default 480s. */
  public Options setSessionTtl(Duration sessionTtl) {
    this.sessionTtl = sessionTtl;
    return this;
  }

  public int getShortSessionShards() {
    return shortSessionShards;
  }

  /** Number of pooled shards that short header-less requests spread across. Default 64. */
  public Options setShortSessionShards(int shortSessionShards) {
    this.shortSessionShards = shortSessionShards;
    return this;
  }

  public int getAffinityLongRequestTokens() {
    return affinityLongRequestTokens;
  }

  /** Estimated-token threshold above which requests use content-hash affinity. Default 8192. */
  public Options setAffinityLongRequestTokens(int affinityLongRequestTokens) {
    this.affinityLongRequestTokens = affinityLongRequestTokens;
    return this;
  }

  public int getAffinityHashWindowTokens() {
    return affinityHashWindowTokens;
  }

  /** Estimated-token budget shared by tools and leading messages for content hashing. */
  public Options setAffinityHashWindowTokens(int affinityHashWindowTokens) {
    this.affinityHashWindowTokens = affinityHashWindowTokens;
    return this;
  }
}
