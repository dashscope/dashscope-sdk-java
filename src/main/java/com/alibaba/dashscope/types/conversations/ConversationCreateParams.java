// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.conversations;

import java.util.List;
import java.util.Map;

/**
 * Create-request params for Conversations (spec §3.2). Both fields optional; validation lives in
 * {@code ConversationValidation} at the service boundary. {@code items} elements must serialize to
 * JSON objects (Map, JsonNode object or typed POJO) — plain strings are rejected.
 */
public final class ConversationCreateParams {
  private final Map<String, String> metadata;
  private final List<Object> items;

  private ConversationCreateParams(Builder b) {
    this.metadata = b.metadata;
    this.items = b.items;
  }

  public static Builder builder() {
    return new Builder();
  }

  public Map<String, String> getMetadata() {
    return metadata;
  }

  public List<Object> getItems() {
    return items;
  }

  public static final class Builder {
    private Map<String, String> metadata;
    private List<Object> items;

    private Builder() {}

    public Builder metadata(Map<String, String> metadata) {
      this.metadata = metadata;
      return this;
    }

    public Builder items(List<Object> items) {
      this.items = items;
      return this;
    }

    public ConversationCreateParams build() {
      return new ConversationCreateParams(this);
    }
  }
}
