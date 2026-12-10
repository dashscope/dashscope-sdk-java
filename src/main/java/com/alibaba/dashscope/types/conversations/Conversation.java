// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.conversations;

import com.alibaba.dashscope.types.common.ResponseBase;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A stored conversation (spec §3). {@code createdAt} is Unix <b>milliseconds</b> per the Python
 * oracle (the DingTalk doc says seconds — see spec appendix A for the divergence).
 */
public final class Conversation extends ResponseBase {
  private String id;
  private String object = "conversation";

  @JsonProperty("created_at")
  private Long createdAt;

  private Map<String, Object> metadata;

  @JsonIgnore private final Map<String, Object> extra = new LinkedHashMap<>();

  public String getId() {
    return id;
  }

  public String getObject() {
    return object;
  }

  /** Unix milliseconds (Python oracle; the design doc's "seconds" is a doc erratum). */
  public Long getCreatedAt() {
    return createdAt;
  }

  public Map<String, Object> getMetadata() {
    return metadata;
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
