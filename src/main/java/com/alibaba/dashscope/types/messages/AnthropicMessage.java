// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.messages;

import com.alibaba.dashscope.types.common.ResponseBase;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** An Anthropic Messages response; {@link #text()} concatenates the text blocks. */
public final class AnthropicMessage extends ResponseBase {
  private String id;
  private String type = "message";
  private String role = "assistant";
  private String model;
  private List<AnthropicContentBlock> content = new ArrayList<>();

  @JsonProperty("stop_reason")
  private String stopReason;

  @JsonProperty("stop_sequence")
  private String stopSequence;

  private AnthropicUsage usage;

  @JsonIgnore private final Map<String, Object> extra = new LinkedHashMap<>();

  public String getId() {
    return id;
  }

  public String getType() {
    return type;
  }

  public String getRole() {
    return role;
  }

  public String getModel() {
    return model;
  }

  public List<AnthropicContentBlock> getContent() {
    return content;
  }

  public String getStopReason() {
    return stopReason;
  }

  public String getStopSequence() {
    return stopSequence;
  }

  public AnthropicUsage getUsage() {
    return usage;
  }

  /** Concatenated text of all type=text blocks (thinking/tool blocks excluded). */
  public String text() {
    StringBuilder sb = new StringBuilder();
    for (AnthropicContentBlock block : content) {
      if ("text".equals(block.getType()) && block.getText() != null) {
        sb.append(block.getText());
      }
    }
    return sb.toString();
  }

  @JsonIgnore
  public Map<String, Object> getExtra() {
    return Collections.unmodifiableMap(extra);
  }

  @JsonAnySetter
  public void putExtra(String key, Object value) {
    extra.put(key, value);
  }
}
