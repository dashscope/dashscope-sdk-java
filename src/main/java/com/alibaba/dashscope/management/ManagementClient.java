// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import java.time.Duration;
import okhttp3.OkHttpClient;

/**
 * Synchronous RAM management client (read-only, design §1). The ToB integration entry point: a
 * backend service constructs one client per tenant credential (AK/SK, STS, or a bridged {@link
 * CredentialProvider}) and reaches workspace / API-key / billing / TokenPlan management without
 * logging into the aliyun console.
 *
 * <p>The client is region-bound ({@code modelstudio.{region}.aliyuncs.com}); {@link
 * #withOptions(ManagementOptions)} derives a new client sharing the credential and connection pool.
 * Write ops are high-risk and deliberately absent.
 */
public final class ManagementClient implements AutoCloseable {
  private final ManagementOptions options;
  private final CredentialProvider credentials;
  private final ManagementTransport transport;
  private final WorkspacesService workspaces;
  private final ApiKeysService apiKeys;
  private final BillingService billing;
  private final TokenPlanService tokenPlan;

  ManagementClient(ManagementOptions options) {
    this(options, options.resolveCredentials(), null);
  }

  private ManagementClient(
      ManagementOptions options, CredentialProvider credentials, ManagementTransport derived) {
    this.options = options;
    this.credentials = credentials;
    this.transport =
        derived != null
            ? derived
            : new ManagementTransport(
                options.resolveEndpoint(),
                credentials,
                options.getTimeout(),
                options.effectiveMaxRetries(),
                options.effectiveRaiseOnError(),
                options.getHttpClient());
    this.workspaces = new WorkspacesService(transport);
    this.apiKeys = new ApiKeysService(transport);
    this.billing = new BillingService(transport);
    this.tokenPlan = new TokenPlanService(transport);
  }

  public static Builder builder() {
    return new Builder();
  }

  /** Business spaces and the model catalog / limits / permissions sub-resources. */
  public WorkspacesService workspaces() {
    return workspaces;
  }

  /** Workspace API keys: list / get (values masked behind SecretValue). */
  public ApiKeysService apiKeys() {
    return apiKeys;
  }

  /** Cost overview and trend. */
  public BillingService billing() {
    return billing;
  }

  /** TokenPlan account, members, seats, subscription and shared packages. */
  public TokenPlanService tokenPlan() {
    return tokenPlan;
  }

  /** The effective region label (default {@code cn-beijing}). */
  public String region() {
    return options.effectiveRegion();
  }

  ManagementTransport transport() {
    return transport;
  }

  /**
   * Derive a new client sharing this one's credential and connection pool; non-null override fields
   * win. Credentials in the overrides rebind as a whole unit — a {@code credentialProvider} or an
   * id+secret pair (optionally with a token); partial credential overrides are rejected and an
   * explicit AK override drops an inherited provider. An injected {@code httpClient} is honored by
   * deriving from it. The derived client never owns the pool — {@link #close()} on it is a no-op
   * for the shared transport.
   */
  public ManagementClient withOptions(ManagementOptions overrides) {
    ManagementOptions merged = ManagementOptions.merge(options, overrides);
    CredentialProvider provider = credentials;
    if (overrides != null
        && (overrides.getCredentialProvider() != null
            || overrides.getAccessKeyId() != null
            || overrides.getAccessKeySecret() != null
            || overrides.getSecurityToken() != null)) {
      provider = merged.resolveCredentials();
    }
    ManagementTransport derived =
        transport.derive(
            merged.resolveEndpoint(),
            provider,
            overrides != null ? overrides.getTimeout() : null,
            merged.effectiveMaxRetries(),
            merged.effectiveRaiseOnError(),
            overrides != null ? overrides.getHttpClient() : null);
    return new ManagementClient(merged, provider, derived);
  }

  @Override
  public void close() {
    transport.close();
  }

  public static final class Builder {
    private final ManagementOptions.Builder options = ManagementOptions.builder();

    private Builder() {}

    public Builder accessKeyId(String accessKeyId) {
      options.accessKeyId(accessKeyId);
      return this;
    }

    public Builder accessKeySecret(String accessKeySecret) {
      options.accessKeySecret(accessKeySecret);
      return this;
    }

    public Builder securityToken(String securityToken) {
      options.securityToken(securityToken);
      return this;
    }

    public Builder credentialProvider(CredentialProvider credentialProvider) {
      options.credentialProvider(credentialProvider);
      return this;
    }

    public Builder region(String region) {
      options.region(region);
      return this;
    }

    public Builder endpoint(String endpoint) {
      options.endpoint(endpoint);
      return this;
    }

    public Builder timeout(Duration timeout) {
      options.timeout(timeout);
      return this;
    }

    public Builder maxRetries(Integer maxRetries) {
      options.maxRetries(maxRetries);
      return this;
    }

    public Builder raiseOnError(Boolean raiseOnError) {
      options.raiseOnError(raiseOnError);
      return this;
    }

    public Builder httpClient(OkHttpClient httpClient) {
      options.httpClient(httpClient);
      return this;
    }

    public ManagementClient build() {
      return new ManagementClient(options.build());
    }
  }
}
