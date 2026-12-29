// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.responses;

import com.alibaba.dashscope.types.common.ResponseBase;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Delete acknowledgement: id + deleted only (no {@code object} field, unlike conversations). */
public final class ResponseDeleted extends ResponseBase {
  private String id;
  private boolean deleted;

  @JsonIgnore private final Map<String, Object> extra = new LinkedHashMap<>();

  public String getId() {
    return id;
  }

  public boolean isDeleted() {
    return deleted;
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
