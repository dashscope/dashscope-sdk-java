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

import com.alibaba.dashscope.applications.cmaas.model.ToolCallFunction;
import com.google.gson.annotations.SerializedName;
import java.util.List;

/** A chat message returned by the inference backend (port of {@code sdk.ResponseMessage}). */
class ResponseMessage {

  @SerializedName("role")
  private String role;

  @SerializedName("content")
  private String content;

  @SerializedName("reasoning_content")
  private String reasoningContent;

  @SerializedName("reasoning")
  private String reasoning;

  @SerializedName("tool_calls")
  private List<ToolCallFunction> toolCalls;

  public String getRole() {
    return role;
  }

  public void setRole(String role) {
    this.role = role;
  }

  public String getContent() {
    return content;
  }

  public void setContent(String content) {
    this.content = content;
  }

  public String getReasoningContent() {
    return reasoningContent;
  }

  public void setReasoningContent(String reasoningContent) {
    this.reasoningContent = reasoningContent;
  }

  public String getReasoning() {
    return reasoning;
  }

  public void setReasoning(String reasoning) {
    this.reasoning = reasoning;
  }

  public List<ToolCallFunction> getToolCalls() {
    return toolCalls;
  }

  public void setToolCalls(List<ToolCallFunction> toolCalls) {
    this.toolCalls = toolCalls;
  }
}
