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

package com.alibaba.dashscope.applications.cmaas.transparency;

import com.google.gson.annotations.SerializedName;
import java.util.List;

/** Decoded Rekor entry body (port of {@code transparency.rekorBody}). */
public class RekorBody {

  @SerializedName("apiVersion")
  private String apiVersion;

  @SerializedName("kind")
  private String kind;

  @SerializedName("spec")
  private Spec spec;

  public String getApiVersion() {
    return apiVersion;
  }

  public void setApiVersion(String apiVersion) {
    this.apiVersion = apiVersion;
  }

  public String getKind() {
    return kind;
  }

  public void setKind(String kind) {
    this.kind = kind;
  }

  public Spec getSpec() {
    return spec;
  }

  public void setSpec(Spec spec) {
    this.spec = spec;
  }

  public static class Spec {

    @SerializedName("payloadHash")
    private PayloadHash payloadHash;

    @SerializedName("signatures")
    private List<Signature> signatures;

    public PayloadHash getPayloadHash() {
      return payloadHash;
    }

    public void setPayloadHash(PayloadHash payloadHash) {
      this.payloadHash = payloadHash;
    }

    public List<Signature> getSignatures() {
      return signatures;
    }

    public void setSignatures(List<Signature> signatures) {
      this.signatures = signatures;
    }
  }

  public static class PayloadHash {

    @SerializedName("algorithm")
    private String algorithm;

    @SerializedName("value")
    private String value;

    public String getAlgorithm() {
      return algorithm;
    }

    public void setAlgorithm(String algorithm) {
      this.algorithm = algorithm;
    }

    public String getValue() {
      return value;
    }

    public void setValue(String value) {
      this.value = value;
    }
  }

  public static class Signature {

    @SerializedName("signature")
    private String signature;

    @SerializedName("verifier")
    private String verifier;

    public String getSignature() {
      return signature;
    }

    public void setSignature(String signature) {
      this.signature = signature;
    }

    public String getVerifier() {
      return verifier;
    }

    public void setVerifier(String verifier) {
      this.verifier = verifier;
    }
  }
}
