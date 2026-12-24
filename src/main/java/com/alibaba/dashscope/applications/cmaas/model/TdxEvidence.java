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

import com.google.gson.annotations.SerializedName;

/** The evidence format when {@code tee_type="tdx"} (port of {@code TdxEvidence}). */
public class TdxEvidence {

  @SerializedName("quote")
  private String quote;

  @SerializedName("cc_eventlog")
  private String ccEventLog;

  public String getQuote() {
    return quote;
  }

  public void setQuote(String quote) {
    this.quote = quote;
  }

  public String getCcEventLog() {
    return ccEventLog;
  }

  public void setCcEventLog(String ccEventLog) {
    this.ccEventLog = ccEventLog;
  }
}
