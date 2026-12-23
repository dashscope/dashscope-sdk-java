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

package com.alibaba.dashscope.applications.cmaas.tdx;

import com.google.gson.JsonElement;
import com.google.gson.annotations.SerializedName;

/**
 * Wrapper response with the raw JSON QE Identity and its signature. The raw bytes are preserved for
 * signature verification.
 */
public class QeIdentityWithSignature {

  @SerializedName("enclaveIdentity")
  private JsonElement enclaveIdentity;

  @SerializedName("signature")
  private String signature;

  private transient byte[] rawEnclaveIdentity;

  public JsonElement getEnclaveIdentity() {
    return enclaveIdentity;
  }

  public void setEnclaveIdentity(JsonElement enclaveIdentity) {
    this.enclaveIdentity = enclaveIdentity;
  }

  public String getSignature() {
    return signature;
  }

  public void setSignature(String signature) {
    this.signature = signature;
  }

  public byte[] getRawEnclaveIdentity() {
    return rawEnclaveIdentity;
  }

  public void setRawEnclaveIdentity(byte[] rawEnclaveIdentity) {
    this.rawEnclaveIdentity = rawEnclaveIdentity;
  }
}
