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

import com.alibaba.dashscope.applications.cmaas.model.AttestationBundle;
import com.google.gson.JsonElement;
import java.time.Instant;

/**
 * TEE attestation verification details (port of {@code sdk.AttestationResult}). {@code verifiedAt}
 * is null when key negotiation continued through attestation fallback. Call {@link
 * #teeDetailsJson()} for TEE-specific key fields.
 */
public class AttestationResult {

  private Instant verifiedAt;
  private AttestationBundle bundle;
  private Throwable fallbackReason;

  public Instant getVerifiedAt() {
    return verifiedAt;
  }

  public AttestationResult setVerifiedAt(Instant verifiedAt) {
    this.verifiedAt = verifiedAt;
    return this;
  }

  public AttestationBundle getBundle() {
    return bundle;
  }

  public AttestationResult setBundle(AttestationBundle bundle) {
    this.bundle = bundle;
    return this;
  }

  public Throwable getFallbackReason() {
    return fallbackReason;
  }

  public AttestationResult setFallbackReason(Throwable fallbackReason) {
    this.fallbackReason = fallbackReason;
    return this;
  }

  public boolean isFallbackUsed() {
    return verifiedAt == null;
  }

  /**
   * Returns TEE-type-specific key fields as JSON for inspection or logging. For TDX this includes
   * mrtd, rtmr, td_attributes, debug_enabled.
   */
  public JsonElement teeDetailsJson() {
    AttestationVerifier.TeeVerifier verifier =
        AttestationVerifier.supportedVerifier(bundle == null ? null : bundle.getTeeType());
    if (verifier == null) {
      throw new IllegalStateException(
          "unsupported TEE type: " + (bundle == null ? "null" : bundle.getTeeType()));
    }
    JsonElement evidence = bundle.getEvidence();
    if (evidence == null) {
      throw new IllegalStateException("missing evidence in attestation bundle");
    }
    return verifier.extractDetails(evidence);
  }
}
