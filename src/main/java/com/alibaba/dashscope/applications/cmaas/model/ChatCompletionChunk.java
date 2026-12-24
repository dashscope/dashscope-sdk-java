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

import com.google.gson.JsonElement;
import com.google.gson.annotations.SerializedName;
import java.util.List;

/** One decrypted streaming choice update (port of {@code sdk.ChatCompletionChunk}). */
public class ChatCompletionChunk {

  @SerializedName("index")
  private int index;

  @SerializedName("content")
  private String content;

  @SerializedName("reasoning_content")
  private String reasoningContent;

  @SerializedName("reasoning")
  private String reasoning;

  @SerializedName("logprobs")
  private JsonElement logprobs;

  @SerializedName("tool_calls")
  private List<ToolCallFunction> toolCalls;

  public ChatCompletionChunk() {}

  public ChatCompletionChunk(int index) {
    this.index = index;
  }

  public int getIndex() {
    return index;
  }

  public ChatCompletionChunk setIndex(int index) {
    this.index = index;
    return this;
  }

  public String getContent() {
    return content;
  }

  public ChatCompletionChunk setContent(String content) {
    this.content = content;
    return this;
  }

  public String getReasoningContent() {
    return reasoningContent;
  }

  public ChatCompletionChunk setReasoningContent(String reasoningContent) {
    this.reasoningContent = reasoningContent;
    return this;
  }

  public String getReasoning() {
    return reasoning;
  }

  public ChatCompletionChunk setReasoning(String reasoning) {
    this.reasoning = reasoning;
    return this;
  }

  public JsonElement getLogprobs() {
    return logprobs;
  }

  public ChatCompletionChunk setLogprobs(JsonElement logprobs) {
    this.logprobs = logprobs;
    return this;
  }

  public List<ToolCallFunction> getToolCalls() {
    return toolCalls;
  }

  public ChatCompletionChunk setToolCalls(List<ToolCallFunction> toolCalls) {
    this.toolCalls = toolCalls;
    return this;
  }
}
