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
import java.util.LinkedHashMap;
import java.util.Map;

/** Token usage statistics (port of {@code sdk.TokenUsage}). */
public class TokenUsage {

  @SerializedName("input_tokens")
  private int promptTokens;

  @SerializedName("output_tokens")
  private int completionTokens;

  @SerializedName("total_tokens")
  private int totalTokens;

  @SerializedName("prompt_tokens_details")
  private Map<String, Object> promptTokensDetails;

  @SerializedName("input_tokens_details")
  private Map<String, Object> inputTokensDetails;

  @SerializedName("output_tokens_details")
  private Map<String, Object> completionTokensDetails;

  private transient Integer reasoningTokens;

  public int getPromptTokens() {
    return promptTokens;
  }

  public void setPromptTokens(int promptTokens) {
    this.promptTokens = promptTokens;
  }

  public int getCompletionTokens() {
    return completionTokens;
  }

  public void setCompletionTokens(int completionTokens) {
    this.completionTokens = completionTokens;
  }

  public int getTotalTokens() {
    return totalTokens;
  }

  public void setTotalTokens(int totalTokens) {
    this.totalTokens = totalTokens;
  }

  public Map<String, Object> getPromptTokensDetails() {
    return promptTokensDetails;
  }

  public void setPromptTokensDetails(Map<String, Object> promptTokensDetails) {
    this.promptTokensDetails = promptTokensDetails;
  }

  public Map<String, Object> getInputTokensDetails() {
    return inputTokensDetails;
  }

  public void setInputTokensDetails(Map<String, Object> inputTokensDetails) {
    this.inputTokensDetails = inputTokensDetails;
  }

  public Map<String, Object> getCompletionTokensDetails() {
    return completionTokensDetails;
  }

  public void setCompletionTokensDetails(Map<String, Object> completionTokensDetails) {
    this.completionTokensDetails = completionTokensDetails;
  }

  public Integer getReasoningTokens() {
    return reasoningTokens;
  }

  public void setReasoningTokens(Integer reasoningTokens) {
    this.reasoningTokens = reasoningTokens;
  }

  /** Backfills the top-level reasoning tokens from {@code output_tokens_details}. */
  public void normalizeReasoningTokens() {
    if (reasoningTokens != null || completionTokensDetails == null) {
      return;
    }
    Object value = completionTokensDetails.get("reasoning_tokens");
    if (value instanceof Number) {
      reasoningTokens = ((Number) value).intValue();
    }
  }

  /**
   * Merges the gateway's {@code input_tokens_details} classification into {@code
   * prompt_tokens_details}, mirroring the Go SDK: unique keys of the legacy {@code
   * prompt_tokens_details} are preserved and a key present in both is overridden by {@code
   * input_tokens_details}. This is a re-classification of the prompt tokens only; the token counts
   * themselves are never touched.
   */
  public void normalizeInputTokensDetails() {
    if (inputTokensDetails == null || inputTokensDetails.isEmpty()) {
      return;
    }
    Map<String, Object> merged =
        promptTokensDetails == null
            ? new LinkedHashMap<>()
            : new LinkedHashMap<>(promptTokensDetails);
    merged.putAll(inputTokensDetails);
    promptTokensDetails = merged;
  }
}
