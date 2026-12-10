// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

/**
 * One immutable credential snapshot used to sign a single management request (design §2.1). Secrets
 * never enter logs: {@link #toString()} masks both the key id and the secret.
 */
public final class ManagementCredential {
  private final String accessKeyId;
  private final String accessKeySecret;
  private final String securityToken;
  private final String providerName;

  public ManagementCredential(String accessKeyId, String accessKeySecret) {
    this(accessKeyId, accessKeySecret, null, null);
  }

  public ManagementCredential(
      String accessKeyId, String accessKeySecret, String securityToken, String providerName) {
    this.accessKeyId = accessKeyId;
    this.accessKeySecret = accessKeySecret;
    this.securityToken = securityToken;
    this.providerName = providerName;
  }

  public String getAccessKeyId() {
    return accessKeyId;
  }

  public String getAccessKeySecret() {
    return accessKeySecret;
  }

  /** STS token; null for a plain long-term AK. */
  public String getSecurityToken() {
    return securityToken;
  }

  /** Provider diagnostic name; sent as {@code x-acs-credentials-provider} when present. */
  public String getProviderName() {
    return providerName;
  }

  @Override
  public String toString() {
    return "ManagementCredential{accessKeyId="
        + Redaction.maskSecret(accessKeyId)
        + ", sts="
        + (securityToken != null && !securityToken.isEmpty())
        + "}";
  }
}
