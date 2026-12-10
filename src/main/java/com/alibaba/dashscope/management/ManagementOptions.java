// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import java.time.Duration;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import okhttp3.OkHttpClient;

/**
 * Immutable settings for {@link ManagementClient} / {@link ManagementAsyncClient} (design §1). The
 * client is region-bound ({@code modelstudio.{region}.aliyuncs.com}); an explicit {@code endpoint}
 * overrides the region-derived host and bypasses region validation so custom gateways stay usable.
 *
 * <p>Credentials resolve a caller-supplied {@link CredentialProvider} first, then explicit AK/STS,
 * then the {@code ALIBABA_CLOUD_*} environment chain — see {@link CredentialChain}.
 */
public final class ManagementOptions {
  public static final String DEFAULT_REGION = "cn-beijing";
  public static final int DEFAULT_MAX_RETRIES = 2;

  private static final Set<String> KNOWN_REGIONS =
      new HashSet<>(
          Arrays.asList(
              "cn-beijing", "cn-hongkong", "ap-southeast-1", "us-east-1", "eu-central-1"));
  // A safe DNS label (RFC 1123): lowercase alphanumerics and inner hyphens, 1–63 chars.
  private static final Pattern REGION_LABEL =
      Pattern.compile("^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$");
  private static final Logger LOGGER = Logger.getLogger(ManagementOptions.class.getName());

  private final String accessKeyId;
  private final String accessKeySecret;
  private final String securityToken;
  private final CredentialProvider credentialProvider;
  private final String region;
  private final String endpoint;
  private final Duration timeout;
  private final Integer maxRetries;
  private final Boolean raiseOnError;
  private final OkHttpClient httpClient;
  private final Executor executor;

  private ManagementOptions(Builder b) {
    this.accessKeyId = b.accessKeyId;
    this.accessKeySecret = b.accessKeySecret;
    this.securityToken = b.securityToken;
    this.credentialProvider = b.credentialProvider;
    this.region = b.region;
    this.endpoint = b.endpoint;
    this.timeout = b.timeout;
    this.maxRetries = b.maxRetries;
    this.raiseOnError = b.raiseOnError;
    this.httpClient = b.httpClient;
    this.executor = b.executor;
  }

  public static Builder builder() {
    return new Builder();
  }

  public Builder toBuilder() {
    return builder()
        .accessKeyId(accessKeyId)
        .accessKeySecret(accessKeySecret)
        .securityToken(securityToken)
        .credentialProvider(credentialProvider)
        .region(region)
        .endpoint(endpoint)
        .timeout(timeout)
        .maxRetries(maxRetries)
        .raiseOnError(raiseOnError)
        .httpClient(httpClient)
        .executor(executor);
  }

  public String getAccessKeyId() {
    return accessKeyId;
  }

  public String getAccessKeySecret() {
    return accessKeySecret;
  }

  public String getSecurityToken() {
    return securityToken;
  }

  public CredentialProvider getCredentialProvider() {
    return credentialProvider;
  }

  /** Region label; null means {@link #DEFAULT_REGION}. */
  public String getRegion() {
    return region;
  }

  /** Explicit host[:port] (optionally scheme-qualified); overrides the region-derived endpoint. */
  public String getEndpoint() {
    return endpoint;
  }

  public Duration getTimeout() {
    return timeout;
  }

  public Integer getMaxRetries() {
    return maxRetries;
  }

  public Boolean getRaiseOnError() {
    return raiseOnError;
  }

  /** Externally injected OkHttpClient; the caller then owns its lifecycle. */
  public OkHttpClient getHttpClient() {
    return httpClient;
  }

  /** Externally injected async executor; the caller owns its lifecycle. */
  public Executor getExecutor() {
    return executor;
  }

  /** Effective region: the explicit value or {@link #DEFAULT_REGION}. */
  public String effectiveRegion() {
    return region != null ? region : DEFAULT_REGION;
  }

  /** Effective retry budget: the explicit value or {@link #DEFAULT_MAX_RETRIES}. */
  public int effectiveMaxRetries() {
    return maxRetries != null ? maxRetries : DEFAULT_MAX_RETRIES;
  }

  /** Effective failure policy: default true (failures raise; false returns failed envelopes). */
  public boolean effectiveRaiseOnError() {
    return raiseOnError == null || raiseOnError;
  }

  /**
   * Resolve the wire endpoint: an explicit endpoint wins verbatim; otherwise the region is
   * validated as a safe DNS label (unknown-but-safe regions warn rather than hard-fail) and
   * expanded to {@code modelstudio.{region}.aliyuncs.com}.
   */
  public String resolveEndpoint() {
    if (endpoint != null && !endpoint.trim().isEmpty()) {
      return endpoint.trim();
    }
    String label = effectiveRegion();
    validateRegion(label);
    return "modelstudio." + label + ".aliyuncs.com";
  }

  /** Reject unsafe region labels; warn on unknown-but-safe ones. */
  public static void validateRegion(String region) {
    if (region == null || !REGION_LABEL.matcher(region).matches()) {
      throw new IllegalArgumentException(
          "invalid region '" + region + "': expected a DNS label like 'cn-beijing'");
    }
    if (!KNOWN_REGIONS.contains(region)) {
      LOGGER.warning(
          "region '"
              + region
              + "' is not a known ModelStudio region; using it as given (endpoint modelstudio."
              + region
              + ".aliyuncs.com)");
    }
  }

  /** The credential chain for these options: explicit provider, else AK/STS, else environment. */
  CredentialProvider resolveCredentials() {
    if (credentialProvider != null) {
      return credentialProvider;
    }
    return CredentialChain.of(accessKeyId, accessKeySecret, securityToken);
  }

  /**
   * Merge overrides onto a base: every non-null override field wins (withOptions semantics), except
   * credentials — they rebind as a whole unit (a provider, or an id+secret pair with optional
   * token). Partial credential overrides are rejected rather than spliced onto the base credential,
   * and an explicit AK override drops an inherited provider.
   */
  public static ManagementOptions merge(ManagementOptions base, ManagementOptions overrides) {
    if (overrides == null) {
      return base;
    }
    Builder b = base.toBuilder();
    if (overrides.credentialProvider != null) {
      b.credentialProvider(overrides.credentialProvider)
          .accessKeyId(null)
          .accessKeySecret(null)
          .securityToken(null);
    } else if (overrides.accessKeyId != null
        || overrides.accessKeySecret != null
        || overrides.securityToken != null) {
      if (overrides.accessKeyId == null || overrides.accessKeySecret == null) {
        throw new IllegalArgumentException(
            "credential overrides must supply accessKeyId and accessKeySecret together "
                + "(or a credentialProvider); refusing to splice a partial override onto the "
                + "base credential");
      }
      b.credentialProvider(null)
          .accessKeyId(overrides.accessKeyId)
          .accessKeySecret(overrides.accessKeySecret)
          .securityToken(overrides.securityToken);
    }
    if (overrides.region != null) {
      b.region(overrides.region);
    }
    if (overrides.endpoint != null) {
      b.endpoint(overrides.endpoint);
    }
    if (overrides.timeout != null) {
      b.timeout(overrides.timeout);
    }
    if (overrides.maxRetries != null) {
      b.maxRetries(overrides.maxRetries);
    }
    if (overrides.raiseOnError != null) {
      b.raiseOnError(overrides.raiseOnError);
    }
    if (overrides.httpClient != null) {
      b.httpClient(overrides.httpClient);
    }
    if (overrides.executor != null) {
      b.executor(overrides.executor);
    }
    return b.build();
  }

  public static final class Builder {
    private String accessKeyId;
    private String accessKeySecret;
    private String securityToken;
    private CredentialProvider credentialProvider;
    private String region;
    private String endpoint;
    private Duration timeout;
    private Integer maxRetries;
    private Boolean raiseOnError;
    private OkHttpClient httpClient;
    private Executor executor;

    private Builder() {}

    public Builder accessKeyId(String accessKeyId) {
      this.accessKeyId = accessKeyId;
      return this;
    }

    public Builder accessKeySecret(String accessKeySecret) {
      this.accessKeySecret = accessKeySecret;
      return this;
    }

    /** STS security token; requires accessKeyId/accessKeySecret as well. */
    public Builder securityToken(String securityToken) {
      this.securityToken = securityToken;
      return this;
    }

    /** Bridge an external credential source (e.g. the official credentials-java provider). */
    public Builder credentialProvider(CredentialProvider credentialProvider) {
      this.credentialProvider = credentialProvider;
      return this;
    }

    /** A ModelStudio region label; default {@link ManagementOptions#DEFAULT_REGION}. */
    public Builder region(String region) {
      this.region = region;
      return this;
    }

    /** Explicit host[:port]; bypasses region validation and the region-derived endpoint. */
    public Builder endpoint(String endpoint) {
      this.endpoint = endpoint;
      return this;
    }

    public Builder timeout(Duration timeout) {
      this.timeout = timeout;
      return this;
    }

    public Builder maxRetries(Integer maxRetries) {
      this.maxRetries = maxRetries;
      return this;
    }

    /** Default true: failures raise exceptions; false: failed envelopes with {@code isError()}. */
    public Builder raiseOnError(Boolean raiseOnError) {
      this.raiseOnError = raiseOnError;
      return this;
    }

    public Builder httpClient(OkHttpClient httpClient) {
      this.httpClient = httpClient;
      return this;
    }

    /** Async executor override; the caller retains lifecycle ownership. */
    public Builder executor(Executor executor) {
      this.executor = executor;
      return this;
    }

    public ManagementOptions build() {
      return new ManagementOptions(this);
    }
  }
}
