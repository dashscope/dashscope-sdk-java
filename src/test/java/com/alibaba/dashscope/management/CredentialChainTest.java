// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.alibaba.dashscope.errors.AuthenticationException;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

/** Credential chain tests (design §5#2): explicit AK/STS, env fallback, partial-credential veto. */
class CredentialChainTest {
  @Test
  void explicitAkResolvesToSnapshot() {
    CredentialProvider provider = CredentialChain.of("ak-id", "ak-secret", null);
    ManagementCredential credential = provider.resolve();
    assertEquals("ak-id", credential.getAccessKeyId());
    assertEquals("ak-secret", credential.getAccessKeySecret());
    assertNull(credential.getSecurityToken());
    // Same snapshot on every resolve: explicit credentials are not re-read from anywhere.
    assertSame(credential, provider.resolve());
  }

  @Test
  void stsTokenIsCarried() {
    ManagementCredential credential =
        CredentialChain.of("ak-id", "ak-secret", "sts-token").resolve();
    assertEquals("sts-token", credential.getSecurityToken());
  }

  @Test
  void partialIdNeverFallsBackToEnvironment() {
    assertThrows(IllegalArgumentException.class, () -> CredentialChain.of("ak-id", null, null));
    assertThrows(IllegalArgumentException.class, () -> CredentialChain.of("ak-id", "  ", null));
  }

  @Test
  void partialSecretNeverFallsBackToEnvironment() {
    assertThrows(IllegalArgumentException.class, () -> CredentialChain.of(null, "ak-secret", null));
  }

  @Test
  void loneTokenIsRejected() {
    assertThrows(IllegalArgumentException.class, () -> CredentialChain.of(null, null, "sts-token"));
  }

  @Test
  @SetEnvironmentVariable(key = "ALIBABA_CLOUD_ACCESS_KEY_ID", value = "env-id")
  @SetEnvironmentVariable(key = "ALIBABA_CLOUD_ACCESS_KEY_SECRET", value = "env-secret")
  @SetEnvironmentVariable(key = "ALIBABA_CLOUD_SECURITY_TOKEN", value = "env-token")
  void environmentChainResolvesWithToken() {
    ManagementCredential credential = CredentialChain.of(null, null, null).resolve();
    assertEquals("env-id", credential.getAccessKeyId());
    assertEquals("env-secret", credential.getAccessKeySecret());
    assertEquals("env-token", credential.getSecurityToken());
    assertEquals("env", credential.getProviderName());
  }

  @Test
  @SetEnvironmentVariable(key = "ALIBABA_CLOUD_ACCESS_KEY_ID", value = "env-id")
  @SetEnvironmentVariable(key = "ALIBABA_CLOUD_ACCESS_KEY_SECRET", value = "env-secret")
  @ClearEnvironmentVariable(key = "ALIBABA_CLOUD_SECURITY_TOKEN")
  void environmentTokenIsOptional() {
    assertNull(CredentialChain.of(null, null, null).resolve().getSecurityToken());
  }

  @Test
  @ClearEnvironmentVariable(key = "ALIBABA_CLOUD_ACCESS_KEY_ID")
  @ClearEnvironmentVariable(key = "ALIBABA_CLOUD_ACCESS_KEY_SECRET")
  @ClearEnvironmentVariable(key = "ALIBABA_CLOUD_SECURITY_TOKEN")
  void missingCredentialsRaiseAuthenticationDiagnostic() {
    CredentialProvider provider = CredentialChain.of(null, null, null);
    AuthenticationException error = assertThrows(AuthenticationException.class, provider::resolve);
    // The diagnostic names both remedies instead of leaking any ambient value.
    org.junit.jupiter.api.Assertions.assertTrue(
        error.getMessage().contains("ALIBABA_CLOUD_ACCESS_KEY_ID"));
  }

  @Test
  @SetEnvironmentVariable(key = "ALIBABA_CLOUD_ACCESS_KEY_ID", value = "env-id")
  @SetEnvironmentVariable(key = "ALIBABA_CLOUD_ACCESS_KEY_SECRET", value = "env-secret")
  void blankExplicitValuesFallThroughToEnvironment() {
    assertEquals("env-id", CredentialChain.of("  ", null, null).resolve().getAccessKeyId());
  }

  @Test
  void explicitProviderWinsOverAkFields() {
    ManagementCredential bridged = new ManagementCredential("bridged-id", "bridged-secret");
    ManagementOptions options =
        ManagementOptions.builder()
            .accessKeyId("ignored-id")
            .accessKeySecret("ignored-secret")
            .credentialProvider(() -> bridged)
            .build();
    assertSame(bridged, options.resolveCredentials().resolve());
  }
}
