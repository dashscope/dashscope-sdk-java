// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.completions;

import com.alibaba.dashscope.types.messages.ToolCall;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Map;

/** Assistant message inside a non-streaming {@link ChatCompletion} choice. */
public class ChatCompletionMessage {
  @JsonProperty("role")
  private String role = "assistant";

  @JsonProperty("content")
  private String content;

  @JsonProperty("reasoning_content")
  private String reasoningContent;

  @JsonProperty("reasoning_signature")
  private String reasoningSignature;

  @JsonProperty("tool_calls")
  private List<ToolCall> toolCalls;

  @JsonProperty("audio")
  private Map<String, Object> audio;

  @JsonProperty("phase")
  private String phase;

  @JsonProperty("status")
  private String status;

  @JsonProperty("extra")
  private Map<String, Object> extra;

  public String getRole() {
    return role;
  }

  public String getContent() {
    return content;
  }

  public String getReasoningContent() {
    return reasoningContent;
  }

  public String getReasoningSignature() {
    return reasoningSignature;
  }

  public List<ToolCall> getToolCalls() {
    return toolCalls;
  }

  /** Audio payload supplied by the service, including id, data, transcript, and expiry fields. */
  public Map<String, Object> getAudio() {
    return audio;
  }

  /** Deep-research phase (e.g. Researching / answer); null for regular chat models. */
  public String getPhase() {
    return phase;
  }

  /** Deep-research message status (e.g. typing / finished); null for regular chat models. */
  public String getStatus() {
    return status;
  }

  /** Model-specific extras carried on output.message (e.g. deep-research references). */
  public Map<String, Object> getExtra() {
    return extra;
  }
}
