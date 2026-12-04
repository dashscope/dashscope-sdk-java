// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio;

import com.alibaba.dashscope.applications.agentstudio.protocol.ConnectionOptions;
import com.alibaba.dashscope.applications.agentstudio.resource.AgentStudioTransports;
import com.alibaba.dashscope.applications.agentstudio.resource.Agents;
import com.alibaba.dashscope.applications.agentstudio.resource.DeploymentRuns;
import com.alibaba.dashscope.applications.agentstudio.resource.Deployments;
import com.alibaba.dashscope.applications.agentstudio.resource.DynamicWorkflows;
import com.alibaba.dashscope.applications.agentstudio.resource.Environments;
import com.alibaba.dashscope.applications.agentstudio.resource.Files;
import com.alibaba.dashscope.applications.agentstudio.resource.MemoryStores;
import com.alibaba.dashscope.applications.agentstudio.resource.Security;
import com.alibaba.dashscope.applications.agentstudio.resource.Sessions;
import com.alibaba.dashscope.applications.agentstudio.resource.Skills;
import com.alibaba.dashscope.applications.agentstudio.resource.Usage;
import com.alibaba.dashscope.applications.agentstudio.resource.Vaults;
import com.alibaba.dashscope.applications.agentstudio.resource.WebhookEndpoints;
import com.alibaba.dashscope.config.ResolvedConfig;
import com.alibaba.dashscope.transport.HttpTransport;
import java.io.Closeable;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

public class AgentStudioClient implements Closeable {
  private final Agents agents;
  private final Deployments deployments;
  private final DeploymentRuns deploymentRuns;
  private final Sessions sessions;
  private final Environments environments;
  private final Skills skills;
  private final Vaults vaults;
  private final MemoryStores memoryStores;
  private final Files files;
  private final WebhookEndpoints webhookEndpoints;
  private final Security security;
  private final Usage usage;
  private final String baseUrl;

  public AgentStudioClient() {
    this(null, null, null, null, null);
  }

  public AgentStudioClient(String workspace) {
    this(null, null, workspace, null, null);
  }

  public AgentStudioClient(String apiKey, String workspace) {
    this(apiKey, null, workspace, null, null);
  }

  public AgentStudioClient(
      String apiKey,
      String baseUrl,
      String workspace,
      String region,
      ConnectionOptions connectionOptions) {
    this(
        resolveBaseUrl(baseUrl, workspace, region),
        AgentStudioTransports.forResource(
            resolveBaseUrl(baseUrl, workspace, region), apiKey, connectionOptions));
  }

  /**
   * Mounted mode (used by {@code DashScopeClient.agentStudio()}): derives from the parent client's
   * transport so both share one connection pool and interceptor chain. Endpoint resolution keeps
   * the agentstudio chain — the parent's 3.0 {@code baseUrl} does not apply. Internal use; not part
   * of the stable surface.
   */
  public AgentStudioClient(HttpTransport parentTransport, ResolvedConfig parentConfig) {
    this(
        resolveBaseUrl(null, parentConfig.getWorkspace(), parentConfig.getRegion()),
        AgentStudioTransports.derive(
            parentTransport,
            resolveBaseUrl(null, parentConfig.getWorkspace(), parentConfig.getRegion()),
            parentConfig.getApiKey(),
            parentConfig.getTimeout()));
  }

  private AgentStudioClient(String baseUrl, HttpTransport transport) {
    this.baseUrl = baseUrl;
    this.agents = new Agents(transport);
    this.deployments = new Deployments(transport);
    this.dynamicWorkflows = new DynamicWorkflows(transport);
    this.deploymentRuns = new DeploymentRuns(transport);
    this.sessions = new Sessions(transport);
    this.environments = new Environments(transport);
    this.files = new Files(transport);
    this.skills = new Skills(transport, this.files);
    this.vaults = new Vaults(transport);
    this.memoryStores = new MemoryStores(transport);
    this.webhookEndpoints = new WebhookEndpoints(transport);
    this.security = new Security(transport);
    this.usage = new Usage(transport);
  }

  public static Builder builder() {
    return new Builder();
  }

  public static class Builder {
    private String apiKey;
    private String baseUrl;
    private String workspace;
    private String region;
    private ConnectionOptions connectionOptions;

    public Builder apiKey(String apiKey) {
      this.apiKey = apiKey;
      return this;
    }

    public Builder baseUrl(String baseUrl) {
      this.baseUrl = baseUrl;
      return this;
    }

    public Builder workspace(String workspace) {
      this.workspace = workspace;
      return this;
    }

    public Builder region(String region) {
      this.region = region;
      return this;
    }

    public Builder connectionOptions(ConnectionOptions connectionOptions) {
      this.connectionOptions = connectionOptions;
      return this;
    }

    public AgentStudioClient build() {
      return new AgentStudioClient(apiKey, baseUrl, workspace, region, connectionOptions);
    }
  }

  public Agents agents() {
    return agents;
  }

  public DynamicWorkflows dynamicWorkflows() {
    return dynamicWorkflows;
  }

  public Deployments deployments() {
    return deployments;
  }

  public DeploymentRuns deploymentRuns() {
    return deploymentRuns;
  }

  public Sessions sessions() {
    return sessions;
  }

  public Environments environments() {
    return environments;
  }

  public Skills skills() {
    return skills;
  }

  public Vaults vaults() {
    return vaults;
  }

  public MemoryStores memoryStores() {
    return memoryStores;
  }

  public Files files() {
    return files;
  }

  public WebhookEndpoints webhookEndpoints() {
    return webhookEndpoints;
  }

  public Security security() {
    return security;
  }

  public Usage usage() {
    return usage;
  }

  public String getBaseUrl() {
    return baseUrl;
  }

  public <T> CompletableFuture<T> async(Supplier<T> supplier) {
    return CompletableFuture.supplyAsync(supplier);
  }

  private final DynamicWorkflows dynamicWorkflows;

  @Override
  public void close() {
    sessions.events().close();
    skills.close();
    files.close();
  }

  private static String resolveBaseUrl(String explicitUrl, String workspace, String region) {
    if (explicitUrl != null && !explicitUrl.isEmpty()) {
      return explicitUrl;
    }
    String envUrl = System.getenv(AgentStudioConstants.ENV_BASE_URL);
    if (envUrl == null || envUrl.isEmpty()) {
      envUrl = System.getenv(AgentStudioConstants.ENV_BASE_URL_ALT);
    }
    if (envUrl != null && !envUrl.isEmpty()) {
      return envUrl;
    }
    return AgentStudioConstants.resolveBaseUrl(workspace, region);
  }
}
