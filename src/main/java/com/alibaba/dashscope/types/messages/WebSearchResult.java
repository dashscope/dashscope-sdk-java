// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.messages;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** A web-search hit inside a web_search_tool_result block; error elements parse leniently too. */
public final class WebSearchResult {
  private String type = "web_search_result";
  private String title;
  private String url;

  @JsonProperty("encrypted_content")
  private String encryptedContent;

  @JsonProperty("page_age")
  private String pageAge;

  @JsonIgnore private final Map<String, Object> extra = new LinkedHashMap<>();

  public String getType() {
    return type;
  }

  public String getTitle() {
    return title;
  }

  public String getUrl() {
    return url;
  }

  public String getEncryptedContent() {
    return encryptedContent;
  }

  public String getPageAge() {
    return pageAge;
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
