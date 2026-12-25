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

import com.alibaba.dashscope.applications.cmaas.transparency.LogEntry;
import com.alibaba.dashscope.applications.cmaas.transparency.ReleaseManifest;
import com.google.gson.annotations.SerializedName;
import java.util.List;

/** Contains data needed for transparency log verification (port of {@code TransparencyData}). */
public class TransparencyData {

  @SerializedName("release_manifest")
  private ReleaseManifest releaseManifest;

  @SerializedName("log_entries")
  private List<LogEntry> logEntries;

  public ReleaseManifest getReleaseManifest() {
    return releaseManifest;
  }

  public void setReleaseManifest(ReleaseManifest releaseManifest) {
    this.releaseManifest = releaseManifest;
  }

  public List<LogEntry> getLogEntries() {
    return logEntries;
  }

  public void setLogEntries(List<LogEntry> logEntries) {
    this.logEntries = logEntries;
  }
}
