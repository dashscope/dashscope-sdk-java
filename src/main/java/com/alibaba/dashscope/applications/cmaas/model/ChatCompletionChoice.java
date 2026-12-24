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
import java.util.List;

/** One non-streaming completion choice (port of {@code sdk.ChatCompletionChoice}). */
public class ChatCompletionChoice {

  private int index;
  private String content;
  private String reasoningContent;
  private String reasoning;
  private String finishReason;
  private JsonElement matchedStop;
  private JsonElement logprobs;
  private List<ToolCallFunction> toolCalls;

  public int getIndex() {
    return index;
  }

  public ChatCompletionChoice setIndex(int index) {
    this.index = index;
    return this;
  }

  public String getContent() {
    return content;
  }

  public ChatCompletionChoice setContent(String content) {
    this.content = content;
    return this;
  }

  public String getReasoningContent() {
    return reasoningContent;
  }

  public ChatCompletionChoice setReasoningContent(String reasoningContent) {
    this.reasoningContent = reasoningContent;
    return this;
  }

  public String getReasoning() {
    return reasoning;
  }

  public ChatCompletionChoice setReasoning(String reasoning) {
    this.reasoning = reasoning;
    return this;
  }

  public String getFinishReason() {
    return finishReason;
  }

  public ChatCompletionChoice setFinishReason(String finishReason) {
    this.finishReason = finishReason;
    return this;
  }

  public JsonElement getMatchedStop() {
    return matchedStop;
  }

  public ChatCompletionChoice setMatchedStop(JsonElement matchedStop) {
    this.matchedStop = matchedStop;
    return this;
  }

  public JsonElement getLogprobs() {
    return logprobs;
  }

  public ChatCompletionChoice setLogprobs(JsonElement logprobs) {
    this.logprobs = logprobs;
    return this;
  }

  public List<ToolCallFunction> getToolCalls() {
    return toolCalls;
  }

  public ChatCompletionChoice setToolCalls(List<ToolCallFunction> toolCalls) {
    this.toolCalls = toolCalls;
    return this;
  }
}
