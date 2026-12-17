// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.conversations;

import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.common.ResponseBase;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A stored conversation item. {@code content} is lenient: a plain string or a list of content
 * blocks; {@link #text()} flattens either shape.
 */
public final class ConversationItem extends ResponseBase {
  private String id;
  private String type = "message";
  private String role;
  private String status;
  private Object content;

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

  public Object getContent() {
    return content;
  }

  /** Concatenated text of the content (plain string or content-block list). */
  public String text() {
    if (content instanceof String) {
      return (String) content;
    }
    if (content instanceof List) {
      StringBuilder sb = new StringBuilder();
      for (Object part : (List<?>) content) {
        ContentPart block = JsonSupport.mapper().convertValue(part, ContentPart.class);
        if (block.getText() != null) {
          sb.append(block.getText());
        }
      }
      return sb.toString();
    }
    return "";
  }

  @JsonIgnore
  public Map<String, Object> getExtra() {
    return Collections.unmodifiableMap(extra);
  }

  @JsonAnySetter
  public void putExtra(String key, Object value) {
    extra.put(key, value);
  }

  /** A conversation content block (input_text / output_text); unknown fields land in extra. */
  public static final class ContentPart {
    private String type;
    private String text;

    @JsonIgnore private final Map<String, Object> extra = new LinkedHashMap<>();

    public String getType() {
      return type;
    }

    public String getText() {
      return text;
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
}
