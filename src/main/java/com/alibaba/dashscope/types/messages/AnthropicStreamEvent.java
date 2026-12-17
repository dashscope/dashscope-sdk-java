// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.messages;

import com.alibaba.dashscope.types.common.ResponseBase;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One Anthropic SSE event: message_start / content_block_start / content_block_delta /
 * content_block_stop / message_delta / message_stop / ping / error — parsed leniently.
 */
public final class AnthropicStreamEvent extends ResponseBase {
  private String type;

  /** Wire field "message"; getter renamed — ResponseBase.getMessage() is the error message. */
  @JsonProperty("message")
  private AnthropicMessage messagePayload;

  private Integer index;

  @JsonProperty("content_block")
  private AnthropicContentBlock contentBlock;

  private Map<String, Object> delta;
  private AnthropicUsage usage;

  @JsonIgnore private final Map<String, Object> extra = new LinkedHashMap<>();

  public String getType() {
    return type;
  }

  /** The message_start payload (wire "message"); distinct from the envelope error message. */
  public AnthropicMessage getMessagePayload() {
    return messagePayload;
  }

  public Integer getIndex() {
    return index;
  }

  public AnthropicContentBlock getContentBlock() {
    return contentBlock;
  }

  public Map<String, Object> getDelta() {
    return delta;
  }

  public AnthropicUsage getUsage() {
    return usage;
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
