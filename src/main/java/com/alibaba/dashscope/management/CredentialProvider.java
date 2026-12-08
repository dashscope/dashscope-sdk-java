// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

/**
 * Credential source for the management surface (design §2.1). {@link #resolve()} is called once
 * per request attempt — including every retry — so a provider that owns refresh (STS rotation,
 * ECS RAM role, OIDC, credentials URI...) can hand back a fresh snapshot each time. Bridge the
 * official {@code credentials-java} client here for provider types the built-in chain does not
 * cover.
 */
@FunctionalInterface
public interface CredentialProvider {
  /** Fetch a credential snapshot; must never log the secret. */
  ManagementCredential resolve();
}