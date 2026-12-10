// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.responses;

import com.alibaba.dashscope.types.responses.ResponseOutputItem.ResponseContentPart;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** One stored input item of a response (input_items.list element); type defaults to "message". */
public final class InputItem {
  private String id;
  private String type = "message";
  private String role;
  private String status;
  private List<ResponseContentPart> content = new ArrayList<>();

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

  public String getStatus() {
    return status;
  }

  public List<ResponseContentPart> getContent() {
    return content;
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
