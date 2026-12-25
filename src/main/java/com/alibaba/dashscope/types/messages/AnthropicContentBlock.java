// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.messages;

import com.alibaba.dashscope.transport.JsonSupport;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * An Anthropic content block: text / thinking / tool_use / tool_result / server-tool results.
 * {@code content} stays lenient (String, list or object); {@link #searchResults()} offers a typed
 * view over web-search hit lists.
 */
public final class AnthropicContentBlock {
  private String type;
  private String text;
  private String thinking;
  private String signature;
  private Object data;
  private String id;
  private String name;
  private Map<String, Object> input;

  @JsonProperty("tool_use_id")
  private String toolUseId;

  private Object content;
  private Map<String, Object> caller;

  @JsonProperty("cache_control")
  private Map<String, Object> cacheControl;

  @JsonIgnore private final Map<String, Object> extra = new LinkedHashMap<>();

  public String getType() {
    return type;
  }

  public String getText() {
    return text;
  }

  public String getThinking() {
    return thinking;
  }

  public String getSignature() {
    return signature;
  }

  public Object getData() {
    return data;
  }

  public String getId() {
    return id;
  }

  public String getName() {
    return name;
  }

  public Map<String, Object> getInput() {
    return input;
  }

  public String getToolUseId() {
    return toolUseId;
  }

  public Object getContent() {
    return content;
  }

  public Map<String, Object> getCaller() {
    return caller;
  }

  public Map<String, Object> getCacheControl() {
    return cacheControl;
  }

  /** Typed view of a web-search result list; non-list content yields an empty list. */
  public List<WebSearchResult> searchResults() {
    List<WebSearchResult> results = new ArrayList<>();
    if (content instanceof List) {
      for (Object element : (List<?>) content) {
        if (element instanceof Map) {
          results.add(JsonSupport.mapper().convertValue(element, WebSearchResult.class));
        }
      }
    }
    return results;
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
