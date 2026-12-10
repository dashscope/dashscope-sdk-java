// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.responses;

import com.alibaba.dashscope.types.common.ResponseBase;
import com.alibaba.dashscope.types.responses.ResponseOutputItem.ResponseContentPart;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One Responses SSE event, lenient across all event types: only the fields relevant to {@code type}
 * are populated. Unknown event types parse and keep unknown fields in {@link #getExtra()}.
 */
public final class ResponseStreamEvent extends ResponseBase {
  private String type;

  @JsonProperty("sequence_number")
  private Integer sequenceNumber;

  private StoredResponse response;
  private ResponseOutputItem item;
  private ResponseContentPart part;
  private String delta;
  private String text;

  @JsonProperty("item_id")
  private String itemId;

  @JsonProperty("output_index")
  private Integer outputIndex;

  @JsonProperty("content_index")
  private Integer contentIndex;

  private Object logprobs;

  @JsonIgnore private final Map<String, Object> extra = new LinkedHashMap<>();

  public String getType() {
    return type;
  }

  public Integer getSequenceNumber() {
    return sequenceNumber;
  }

  public StoredResponse getResponse() {
    return response;
  }

  public ResponseOutputItem getItem() {
    return item;
  }

  public ResponseContentPart getPart() {
    return part;
  }

  public String getDelta() {
    return delta;
  }

  public String getText() {
    return text;
  }

  public String getItemId() {
    return itemId;
  }

  public Integer getOutputIndex() {
    return outputIndex;
  }

  public Integer getContentIndex() {
    return contentIndex;
  }

  public Object getLogprobs() {
    return logprobs;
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
