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
import java.util.Map;

/**
 * OpenAI-compatible chat completion request (port of {@code sdk.ChatCompletionRequest}). Messages
 * and RequestID are handled separately from JSON serialization.
 */
public class ChatCompletionRequest {

  private transient String requestId;

  private transient List<Message> messages;

  @SerializedName("stream")
  private boolean stream;

  @SerializedName("temperature")
  private Double temperature;

  @SerializedName("top_p")
  private Double topP;

  @SerializedName("top_k")
  private Integer topK;

  @SerializedName("max_tokens")
  private Integer maxTokens;

  @SerializedName("frequency_penalty")
  private Double frequencyPenalty;

  @SerializedName("presence_penalty")
  private Double presencePenalty;

  @SerializedName("repetition_penalty")
  private Double repetitionPenalty;

  @SerializedName("thinking_token_budget")
  private Integer thinkingTokenBudget;

  @SerializedName("reasoning_effort")
  private String reasoningEffort;

  @SerializedName("logprobs")
  private Boolean logprobs;

  @SerializedName("top_logprobs")
  private Integer topLogprobs;

  @SerializedName("n")
  private Integer n;

  @SerializedName("seed")
  private Integer seed;

  @SerializedName("stop")
  private List<String> stop;

  @SerializedName("stop_token_ids")
  private List<Integer> stopTokenIds;

  @SerializedName("response_format")
  private JsonElement responseFormat;

  @SerializedName("stream_options")
  private ChatCompletionStreamOptions streamOptions;

  @SerializedName("tools")
  private List<ToolFunction> tools;

  @SerializedName("tool_choice")
  private JsonElement toolChoice;

  @SerializedName("parallel_tool_calls")
  private Boolean parallelToolCalls;

  @SerializedName("chat_template_kwargs")
  private Map<String, Object> chatTemplateKwargs;

  /**
   * Reserved compatibility field. Confidential inference rejects non-empty arbitrary properties so
   * unknown data cannot bypass the wire allowlist and be sent without application-layer encryption.
   * Use the typed fields, including {@link #setChatTemplateKwargs(Map)}, instead.
   */
  private transient Map<String, Object> additionalProperties;

  public String getRequestId() {
    return requestId;
  }

  public ChatCompletionRequest setRequestId(String requestId) {
    this.requestId = requestId;
    return this;
  }

  public List<Message> getMessages() {
    return messages;
  }

  public ChatCompletionRequest setMessages(List<Message> messages) {
    this.messages = messages;
    return this;
  }

  public boolean isStream() {
    return stream;
  }

  public ChatCompletionRequest setStream(boolean stream) {
    this.stream = stream;
    return this;
  }

  public Double getTemperature() {
    return temperature;
  }

  public ChatCompletionRequest setTemperature(Double temperature) {
    this.temperature = temperature;
    return this;
  }

  public Double getTopP() {
    return topP;
  }

  public ChatCompletionRequest setTopP(Double topP) {
    this.topP = topP;
    return this;
  }

  public Integer getTopK() {
    return topK;
  }

  public ChatCompletionRequest setTopK(Integer topK) {
    this.topK = topK;
    return this;
  }

  public Integer getMaxTokens() {
    return maxTokens;
  }

  public ChatCompletionRequest setMaxTokens(Integer maxTokens) {
    this.maxTokens = maxTokens;
    return this;
  }

  public Double getFrequencyPenalty() {
    return frequencyPenalty;
  }

  public ChatCompletionRequest setFrequencyPenalty(Double frequencyPenalty) {
    this.frequencyPenalty = frequencyPenalty;
    return this;
  }

  public Double getPresencePenalty() {
    return presencePenalty;
  }

  public ChatCompletionRequest setPresencePenalty(Double presencePenalty) {
    this.presencePenalty = presencePenalty;
    return this;
  }

  public Double getRepetitionPenalty() {
    return repetitionPenalty;
  }

  public ChatCompletionRequest setRepetitionPenalty(Double repetitionPenalty) {
    this.repetitionPenalty = repetitionPenalty;
    return this;
  }

  public Integer getThinkingTokenBudget() {
    return thinkingTokenBudget;
  }

  public ChatCompletionRequest setThinkingTokenBudget(Integer thinkingTokenBudget) {
    this.thinkingTokenBudget = thinkingTokenBudget;
    return this;
  }

  public String getReasoningEffort() {
    return reasoningEffort;
  }

  public ChatCompletionRequest setReasoningEffort(String reasoningEffort) {
    this.reasoningEffort = reasoningEffort;
    return this;
  }

  public Boolean getLogprobs() {
    return logprobs;
  }

  public ChatCompletionRequest setLogprobs(Boolean logprobs) {
    this.logprobs = logprobs;
    return this;
  }

  public Integer getTopLogprobs() {
    return topLogprobs;
  }

  public ChatCompletionRequest setTopLogprobs(Integer topLogprobs) {
    this.topLogprobs = topLogprobs;
    return this;
  }

  public Integer getN() {
    return n;
  }

  public ChatCompletionRequest setN(Integer n) {
    this.n = n;
    return this;
  }

  public Integer getSeed() {
    return seed;
  }

  public ChatCompletionRequest setSeed(Integer seed) {
    this.seed = seed;
    return this;
  }

  public List<String> getStop() {
    return stop;
  }

  public ChatCompletionRequest setStop(List<String> stop) {
    if (stop != null && stop.isEmpty()) {
      stop = null;
    }
    this.stop = stop;
    return this;
  }

  public List<Integer> getStopTokenIds() {
    return stopTokenIds;
  }

  public ChatCompletionRequest setStopTokenIds(List<Integer> stopTokenIds) {
    if (stopTokenIds != null && stopTokenIds.isEmpty()) {
      stopTokenIds = null;
    }
    this.stopTokenIds = stopTokenIds;
    return this;
  }

  public JsonElement getResponseFormat() {
    return responseFormat;
  }

  public ChatCompletionRequest setResponseFormat(JsonElement responseFormat) {
    this.responseFormat = responseFormat;
    return this;
  }

  public ChatCompletionStreamOptions getStreamOptions() {
    return streamOptions;
  }

  public ChatCompletionRequest setStreamOptions(ChatCompletionStreamOptions streamOptions) {
    this.streamOptions = streamOptions;
    return this;
  }

  public List<ToolFunction> getTools() {
    return tools;
  }

  public ChatCompletionRequest setTools(List<ToolFunction> tools) {
    if (tools != null && tools.isEmpty()) {
      tools = null;
    }
    this.tools = tools;
    return this;
  }

  public JsonElement getToolChoice() {
    return toolChoice;
  }

  public ChatCompletionRequest setToolChoice(JsonElement toolChoice) {
    this.toolChoice = toolChoice;
    return this;
  }

  public Boolean getParallelToolCalls() {
    return parallelToolCalls;
  }

  public ChatCompletionRequest setParallelToolCalls(Boolean parallelToolCalls) {
    this.parallelToolCalls = parallelToolCalls;
    return this;
  }

  public Map<String, Object> getChatTemplateKwargs() {
    return chatTemplateKwargs;
  }

  public ChatCompletionRequest setChatTemplateKwargs(Map<String, Object> chatTemplateKwargs) {
    if (chatTemplateKwargs != null && chatTemplateKwargs.isEmpty()) {
      chatTemplateKwargs = null;
    }
    this.chatTemplateKwargs = chatTemplateKwargs;
    return this;
  }

  public Map<String, Object> getAdditionalProperties() {
    return additionalProperties;
  }

  public ChatCompletionRequest setAdditionalProperties(Map<String, Object> additionalProperties) {
    if (additionalProperties != null && additionalProperties.isEmpty()) {
      additionalProperties = null;
    }
    this.additionalProperties = additionalProperties;
    return this;
  }
}
