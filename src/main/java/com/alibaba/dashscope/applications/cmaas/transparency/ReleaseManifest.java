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
import java.util.ArrayList;
import java.util.List;

/** Release manifest (port of {@code transparency.ReleaseManifest}). */
public class ReleaseManifest {

  @SerializedName("schemaVersion")
  private String schemaVersion;

  @SerializedName("measurements")
  private List<Measurement> measurements = new ArrayList<>();

  public String getSchemaVersion() {
    return schemaVersion;
  }

  public void setSchemaVersion(String schemaVersion) {
    this.schemaVersion = schemaVersion;
  }

  public List<Measurement> getMeasurements() {
    return measurements;
  }

  public void setMeasurements(List<Measurement> measurements) {
    this.measurements = measurements;
  }

  public Measurement findMeasurement(String measurementType) {
    if (measurements == null) {
      return null;
    }
    for (Measurement measurement : measurements) {
      if (measurementType.equals(measurement.getType())) {
        return measurement;
      }
    }
    return null;
  }
}
