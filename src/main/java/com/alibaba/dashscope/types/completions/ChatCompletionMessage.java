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
}
