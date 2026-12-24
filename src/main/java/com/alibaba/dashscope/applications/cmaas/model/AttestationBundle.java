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

package com.alibaba.dashscope.applications.cmaas.model;

import com.google.gson.JsonElement;
import com.google.gson.annotations.SerializedName;

/**
 * Packages all data needed for key negotiation (port of {@code pkg/attestation.AttestationBundle}).
 */
public class AttestationBundle {

  @SerializedName("tee_type")
  private String teeType;

  @SerializedName("server_public_key")
  private String serverPublicKey;

  @SerializedName("ephemeral_key_share")
  private String ephemeralKeyShare;

  @SerializedName("signature")
  private String signature;

  @SerializedName("evidence")
  private JsonElement evidence;

  @SerializedName("transparency")
  private TransparencyData transparency;

  public String getTeeType() {
    return teeType;
  }

  public void setTeeType(String teeType) {
    this.teeType = teeType;
  }

  public String getServerPublicKey() {
    return serverPublicKey;
  }

  public void setServerPublicKey(String serverPublicKey) {
    this.serverPublicKey = serverPublicKey;
  }

  public String getEphemeralKeyShare() {
    return ephemeralKeyShare;
  }

  public void setEphemeralKeyShare(String ephemeralKeyShare) {
    this.ephemeralKeyShare = ephemeralKeyShare;
  }

  public String getSignature() {
    return signature;
  }

  public void setSignature(String signature) {
    this.signature = signature;
  }

  public JsonElement getEvidence() {
    return evidence;
  }

  public void setEvidence(JsonElement evidence) {
    this.evidence = evidence;
  }

  public TransparencyData getTransparency() {
    return transparency;
  }

  public void setTransparency(TransparencyData transparency) {
    this.transparency = transparency;
  }
}
