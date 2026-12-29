// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.messages;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Anthropic usage counters. {@code promptTokensDetails.cached_tokens} equals {@code
 * cacheReadInputTokens} — the same tokens reported twice; never add them together.
 */
public final class AnthropicUsage {
  @JsonProperty("input_tokens")
  private int inputTokens;

  @JsonProperty("output_tokens")
  private int outputTokens;

  @JsonProperty("cache_creation_input_tokens")
  private int cacheCreationInputTokens;

  @JsonProperty("cache_read_input_tokens")
  private int cacheReadInputTokens;

  @JsonProperty("server_tool_use")
  private AnthropicServerToolUsage serverToolUse;

  @JsonProperty("cache_creation")
  private AnthropicCacheCreation cacheCreation;

  @JsonProperty("prompt_tokens_details")
  private Map<String, Object> promptTokensDetails;

  @JsonIgnore private final Map<String, Object> extra = new LinkedHashMap<>();

  public int getInputTokens() {
    return inputTokens;
  }

  public int getOutputTokens() {
    return outputTokens;
  }

  public int getCacheCreationInputTokens() {
    return cacheCreationInputTokens;
  }

  public int getCacheReadInputTokens() {
    return cacheReadInputTokens;
  }

  public AnthropicServerToolUsage getServerToolUse() {
    return serverToolUse;
  }

  public AnthropicCacheCreation getCacheCreation() {
    return cacheCreation;
  }

  /** cached_tokens here duplicates cacheReadInputTokens — do not double-count. */
  public Map<String, Object> getPromptTokensDetails() {
    return promptTokensDetails;
  }

  @JsonIgnore
  public Map<String, Object> getExtra() {
    return Collections.unmodifiableMap(extra);
  }

  @JsonAnySetter
  public void putExtra(String key, Object value) {
    extra.put(key, value);
  }

  /** Server-tool request counters carried on usage. */
  public static final class AnthropicServerToolUsage {
    @JsonProperty("web_search_requests")
    private int webSearchRequests;

    @JsonProperty("web_fetch_requests")
    private int webFetchRequests;

    @JsonIgnore private final Map<String, Object> extra = new LinkedHashMap<>();

    public int getWebSearchRequests() {
      return webSearchRequests;
    }

    public int getWebFetchRequests() {
      return webFetchRequests;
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

  /** Cache-write token breakdown by TTL bucket. */
  public static final class AnthropicCacheCreation {
    @JsonProperty("ephemeral_5m_input_tokens")
    private int ephemeral5mInputTokens;

    @JsonProperty("ephemeral_1h_input_tokens")
    private int ephemeral1hInputTokens;

    @JsonIgnore private final Map<String, Object> extra = new LinkedHashMap<>();

    public int getEphemeral5mInputTokens() {
      return ephemeral5mInputTokens;
    }

    public int getEphemeral1hInputTokens() {
      return ephemeral1hInputTokens;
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
