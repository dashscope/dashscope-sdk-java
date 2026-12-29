// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.conversations;

import com.alibaba.dashscope.types.common.ResponseBase;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Deletion receipt for a conversation item: {@code id} + {@code deleted}. */
public final class ConversationItemDeleted extends ResponseBase {
  private String id;
  private boolean deleted;
  private String object = "conversation.item.deleted";

  @JsonIgnore private final Map<String, Object> extra = new LinkedHashMap<>();

  public String getId() {
    return id;
  }

  public boolean isDeleted() {
    return deleted;
  }

  public String getObject() {
    return object;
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
