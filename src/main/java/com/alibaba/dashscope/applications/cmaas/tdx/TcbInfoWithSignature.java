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
 * Wrapper response with the raw JSON TCB Info and its signature. The raw bytes are preserved for
 * signature verification.
 */
public class TcbInfoWithSignature {

  @SerializedName("tcbInfo")
  private JsonElement tcbInfo;

  @SerializedName("signature")
  private String signature;

  private transient byte[] rawTcbInfo;

  public JsonElement getTcbInfo() {
    return tcbInfo;
  }

  public void setTcbInfo(JsonElement tcbInfo) {
    this.tcbInfo = tcbInfo;
  }

  public String getSignature() {
    return signature;
  }

  public void setSignature(String signature) {
    this.signature = signature;
  }

  public byte[] getRawTcbInfo() {
    return rawTcbInfo;
  }

  public void setRawTcbInfo(byte[] rawTcbInfo) {
    this.rawTcbInfo = rawTcbInfo;
  }
}
