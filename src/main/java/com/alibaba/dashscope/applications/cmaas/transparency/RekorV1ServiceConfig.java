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

/** Configuration for a Rekor v1 transparency log service instance. */
public class RekorV1ServiceConfig {

  private String logUrl;
  private String rekorV1PubKeyPem;
  private String logEntryPubKeyPem;

  public RekorV1ServiceConfig() {}

  public String getLogUrl() {
    return logUrl;
  }

  public void setLogUrl(String logUrl) {
    this.logUrl = logUrl;
  }

  public String getRekorV1PubKeyPem() {
    return rekorV1PubKeyPem;
  }

  public void setRekorV1PubKeyPem(String rekorV1PubKeyPem) {
    this.rekorV1PubKeyPem = rekorV1PubKeyPem;
  }

  public String getLogEntryPubKeyPem() {
    return logEntryPubKeyPem;
  }

  public void setLogEntryPubKeyPem(String logEntryPubKeyPem) {
    this.logEntryPubKeyPem = logEntryPubKeyPem;
  }
}
