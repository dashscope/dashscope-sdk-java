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
import com.google.gson.annotations.SerializedName;

/** Output structure for key negotiation responses (port of {@code KeyNegotiationOutput}). */
class KeyNegotiationOutput {

  @SerializedName("protocol_version")
  private int protocolVersion;

  @SerializedName("session_key_id")
  private String sessionKeyId;

  @SerializedName("attestation_bundle")
  private AttestationBundle attestationBundle;

  public int getProtocolVersion() {
    return protocolVersion;
  }

  public void setProtocolVersion(int protocolVersion) {
    this.protocolVersion = protocolVersion;
  }

  public String getSessionKeyId() {
    return sessionKeyId;
  }

  public void setSessionKeyId(String sessionKeyId) {
    this.sessionKeyId = sessionKeyId;
  }

  public AttestationBundle getAttestationBundle() {
    return attestationBundle;
  }

  public void setAttestationBundle(AttestationBundle attestationBundle) {
    this.attestationBundle = attestationBundle;
  }
}
