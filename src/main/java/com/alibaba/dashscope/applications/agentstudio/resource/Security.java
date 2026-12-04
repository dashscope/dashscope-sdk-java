// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.resource;

import com.alibaba.dashscope.applications.agentstudio.common.FlattenResultBase;
import com.alibaba.dashscope.applications.agentstudio.param.SecurityListAgentLogsParam;
import com.alibaba.dashscope.applications.agentstudio.protocol.ConnectionOptions;
import com.alibaba.dashscope.transport.HttpTransport;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import lombok.Data;
import lombok.EqualsAndHashCode;

public final class Security {
  private final HttpTransport transport;

  public Security(String baseUrl, ConnectionOptions connectionOptions, String apiKey) {
    this(AgentStudioTransports.forResource(baseUrl, apiKey, connectionOptions));
  }

  // Internal: mounted mode (AgentStudioClient wiring); not part of the stable surface.
  public Security(HttpTransport transport) {
    this.transport = transport;
  }

  // ── sync ──

  public SecurityOverview overview() {
    return AsyncHelper.joinAndUnwrap(overviewAsync());
  }

  public SecurityAlertList listAgentLogs(SecurityListAgentLogsParam param) {
    return AsyncHelper.joinAndUnwrap(listAgentLogsAsync(param));
  }

  // ── async ──

  public CompletableFuture<SecurityOverview> overviewAsync() {
    return AsyncHelper.supplyAsync(
            () -> AgentStudioHttp.get(transport, "security/overview", null, null))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, SecurityOverview.class));
  }

  public CompletableFuture<SecurityAlertList> listAgentLogsAsync(SecurityListAgentLogsParam param) {
    if (param == null) {
      param = SecurityListAgentLogsParam.builder().build();
    }
    String query = param.toQueryString();
    String path = query.isEmpty() ? "security/agent_logs" : "security/agent_logs?" + query;
    return AsyncHelper.supplyAsync(() -> AgentStudioHttp.get(transport, path, null, null))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, SecurityAlertList.class));
  }

  @Data
  @EqualsAndHashCode(callSuper = true)
  public static class SecurityOverview extends FlattenResultBase {
    @JsonProperty("capabilities")
    private List<SecurityOverview.SecurityCapability> capabilities;

    @JsonProperty("protection")
    private List<SecurityOverview.SecurityCapability> protection;

    @JsonProperty("content_safety")
    private SecurityOverview.SecurityScanStat contentSafety;

    @JsonProperty("file_scan")
    private SecurityOverview.SecurityScanStat fileScan;

    @JsonProperty("skill_scan")
    private SecurityOverview.SecurityScanStat skillScan;

    @Data
    public static class SecurityCapability {
      @JsonProperty("key")
      private String key;

      @JsonProperty("enabled")
      private Boolean enabled;
    }

    @Data
    public static class SecurityScanStat {
      @JsonProperty("hit")
      private Long hit;

      @JsonProperty("scanned")
      private Long scanned;
    }
  }

  @Data
  @EqualsAndHashCode(callSuper = true)
  public static class SecurityAlertList extends FlattenResultBase {
    @JsonProperty("stats")
    private SecurityAlertList.SecurityAlertStats stats;

    @JsonProperty("data")
    private List<SecurityAlertList.SecurityAlert> data;

    @JsonProperty("next_page")
    private String nextPage;

    @Data
    public static class SecurityAlertStats {
      @JsonProperty("total")
      private Long total;

      @JsonProperty("high")
      private Long high;

      @JsonProperty("medium")
      private Long medium;

      @JsonProperty("low")
      private Long low;
    }

    @Data
    public static class SecurityAlert {
      @JsonProperty("alert_id")
      private String alertId;

      @JsonProperty("risk_level")
      private String riskLevel;

      @JsonProperty("risk_name")
      private String riskName;

      @JsonProperty("risk_desc")
      private String riskDesc;

      @JsonProperty("asset_type")
      private String assetType;

      @JsonProperty("asset_name")
      private String assetName;

      @JsonProperty("app_id")
      private String appId;

      @JsonProperty("app_name")
      private String appName;

      @JsonProperty("agent_name")
      private String agentName;

      @JsonProperty("status")
      private String status;

      @JsonProperty("source")
      private String source;

      @JsonProperty("check_time")
      private String checkTime;

      @JsonProperty("handle_time")
      private String handleTime;

      @JsonProperty("vendor")
      private String vendor;
    }
  }
}
