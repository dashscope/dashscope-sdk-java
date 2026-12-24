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

package com.alibaba.dashscope.applications.cmaas;

import com.google.gson.JsonElement;
import com.google.gson.annotations.SerializedName;
import java.util.Map;

/** Internal DashScope protocol message types (port of {@code sdk.DashScopeMessage}). */
final class DashScopeMessage {

  @SerializedName("header")
  public DashScopeHeader header;

  @SerializedName("payload")
  public DashScopePayload payload;

  public DashScopeMessage() {}

  public DashScopeMessage(DashScopeHeader header, DashScopePayload payload) {
    this.header = header;
    this.payload = payload;
  }

  public static class DashScopeHeader {

    @SerializedName("task_id")
    public String taskId;

    @SerializedName("streaming")
    public String streaming;

    @SerializedName("action")
    public String action;

    @SerializedName("event")
    public String event;

    @SerializedName("error_code")
    public String errorCode;

    @SerializedName("error_name")
    public String errorName;

    @SerializedName("error_message")
    public String errorMessage;

    @SerializedName("status_code")
    public int statusCode;

    @SerializedName("status_name")
    public String statusName;

    @SerializedName("status_message")
    public String statusMessage;

    @SerializedName("attributes")
    public Map<String, Object> attributes;
  }

  public static class DashScopePayload {

    @SerializedName("task_group")
    public String taskGroup;

    @SerializedName("task")
    public String task;

    @SerializedName("function")
    public String function;

    @SerializedName("model")
    public String model;

    @SerializedName("input")
    public Map<String, Object> input;

    @SerializedName("parameters")
    public Map<String, Object> parameters;

    @SerializedName("output")
    public JsonElement output;

    @SerializedName("usage")
    public JsonElement usage;
  }
}
