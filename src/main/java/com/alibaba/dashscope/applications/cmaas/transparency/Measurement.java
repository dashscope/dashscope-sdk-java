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

import com.alibaba.dashscope.applications.cmaas.CmaasErrors;
import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import com.google.gson.annotations.SerializedName;
import java.util.Objects;

/** A single release manifest measurement (port of {@code transparency.Measurement}). */
public class Measurement {

  @SerializedName("type")
  private String type;

  @SerializedName("value")
  private JsonElement value;

  public Measurement() {}

  public Measurement(String type, JsonElement value) {
    this.type = type;
    this.value = value;
  }

  public static Measurement newStringMeasurement(String measurementType, String value) {
    return new Measurement(measurementType, new JsonPrimitive(value));
  }

  public String getType() {
    return type;
  }

  public void setType(String type) {
    this.type = type;
  }

  public JsonElement getValue() {
    return value;
  }

  public void setValue(JsonElement value) {
    this.value = value;
  }

  /** Returns the measurement value, which must be a JSON string. */
  public String stringValue() {
    if (value == null || !(value.isJsonPrimitive() && value.getAsJsonPrimitive().isString())) {
      throw CmaasErrors.of("measurement " + type + " value must be a string");
    }
    return value.getAsString();
  }

  /** Raw (compact encoded) representation of the value, mirroring Go's json.RawMessage. */
  public String rawValue() {
    if (value == null || value.isJsonNull()) {
      return "";
    }
    return value.toString();
  }

  @Override
  public boolean equals(Object o) {
    if (this == o) {
      return true;
    }
    if (!(o instanceof Measurement)) {
      return false;
    }
    Measurement that = (Measurement) o;
    return Objects.equals(type, that.type) && Objects.equals(rawValue(), that.rawValue());
  }

  @Override
  public int hashCode() {
    return Objects.hash(type, rawValue());
  }
}
