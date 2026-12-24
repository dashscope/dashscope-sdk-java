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

import com.google.gson.JsonElement;
import com.google.gson.annotations.SerializedName;

/** One transparency log entry as embedded in the attestation bundle. */
public class LogEntry {

  @SerializedName("type")
  private String type;

  @SerializedName("url")
  private String url;

  @SerializedName("log_entry")
  private JsonElement entry;

  @SerializedName("entry_verifier")
  private VerificationMaterial entryVerifier;

  @SerializedName("log_verifier")
  private LogVerifier logVerifier;

  public String getType() {
    return type;
  }

  public void setType(String type) {
    this.type = type;
  }

  public String getUrl() {
    return url;
  }

  public void setUrl(String url) {
    this.url = url;
  }

  public JsonElement getEntry() {
    return entry;
  }

  public void setEntry(JsonElement entry) {
    this.entry = entry;
  }

  public VerificationMaterial getEntryVerifier() {
    return entryVerifier;
  }

  public void setEntryVerifier(VerificationMaterial entryVerifier) {
    this.entryVerifier = entryVerifier;
  }

  public LogVerifier getLogVerifier() {
    return logVerifier;
  }

  public void setLogVerifier(LogVerifier logVerifier) {
    this.logVerifier = logVerifier;
  }
}
