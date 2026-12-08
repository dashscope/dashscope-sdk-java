// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import com.alibaba.dashscope.errors.AuthenticationException;

/**
 * The built-in management credential chain (design §2.1), hand-written with zero new runtime
 * dependencies: explicit AK/STS first, then the {@code ALIBABA_CLOUD_*} environment variables, then
 * a clear diagnostic. ECS RAM role / OIDC / credentials URI are deliberately not built in — bridge
 * the official {@code credentials-java} through {@link CredentialProvider} instead.
 *
 * <p>A <em>partial</em> explicit credential (id without secret, or a lone token) is rejected
 * immediately and never falls through to the environment: silently signing with ambient host
 * credentials would swap a tenant's identity in a multi-tenant backend.
 */
final class CredentialChain {
  private CredentialChain() {}

  static final String ENV_ACCESS_KEY_ID = "ALIBABA_CLOUD_ACCESS_KEY_ID";
  static final String ENV_ACCESS_KEY_SECRET = "ALIBABA_CLOUD_ACCESS_KEY_SECRET";
  static final String ENV_SECURITY_TOKEN = "ALIBABA_CLOUD_SECURITY_TOKEN";

  /** Build the chain for builder-supplied credentials; validates the partial-AK veto eagerly. */
  static CredentialProvider of(String accessKeyId, String accessKeySecret, String securityToken) {
    boolean anyPresent =
        notBlank(accessKeyId) || notBlank(accessKeySecret) || notBlank(securityToken);
    if (anyPresent) {
      if (!notBlank(accessKeyId) || !notBlank(accessKeySecret)) {
        throw new IllegalArgumentException(
            "accessKeyId and accessKeySecret must be provided together; "
                + "refusing to fall back to ambient credentials");
      }
      ManagementCredential snapshot =
          new ManagementCredential(accessKeyId, accessKeySecret, blankToNull(securityToken), null);
      return () -> snapshot;
    }
    // Environment is read on every resolve() so a rotated export (or a test mutating the env)
    // is picked up without rebuilding the client.
    return CredentialChain::fromEnvironment;
  }

  private static ManagementCredential fromEnvironment() {
    String id = System.getenv(ENV_ACCESS_KEY_ID);
    String secret = System.getenv(ENV_ACCESS_KEY_SECRET);
    if (!notBlank(id) || !notBlank(secret)) {
      throw new AuthenticationException(
          "no management credentials found: set accessKeyId/accessKeySecret (or a "
              + "credentialProvider) on ManagementOptions, or export "
              + ENV_ACCESS_KEY_ID
              + " and "
              + ENV_ACCESS_KEY_SECRET
              + " (optionally "
              + ENV_SECURITY_TOKEN
              + " for STS)",
          null,
          null,
          null,
          null,
          null);
    }
    return new ManagementCredential(
        id, secret, blankToNull(System.getenv(ENV_SECURITY_TOKEN)), "env");
  }

  private static boolean notBlank(String value) {
    return value != null && !value.trim().isEmpty();
  }

  private static String blankToNull(String value) {
    return notBlank(value) ? value : null;
  }
}
