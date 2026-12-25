// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.responses;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Responses usage: input/output/total counters plus both generations of cache details. */
public final class ResponseUsage {
  @JsonProperty("input_tokens")
  private long inputTokens;

  @JsonProperty("output_tokens")
  private long outputTokens;

  @JsonProperty("total_tokens")
  private long totalTokens;

  @JsonProperty("input_tokens_details")
  private InputTokensDetails inputTokensDetails;

  @JsonProperty("output_tokens_details")
  private OutputTokensDetails outputTokensDetails;

  @JsonProperty("x_details")
  private List<Map<String, Object>> xDetails = new ArrayList<>();

  @JsonProperty("x_tools")
  private Map<String, Object> xTools;

  private Map<String, Object> plugins;

  @JsonProperty("prompt_tokens_details")
  private Map<String, Object> promptTokensDetails;

  @JsonIgnore private final Map<String, Object> extra = new LinkedHashMap<>();

  public long getInputTokens() {
    return inputTokens;
  }

  public long getOutputTokens() {
    return outputTokens;
  }

  public long getTotalTokens() {
    return totalTokens;
  }

  public InputTokensDetails getInputTokensDetails() {
    return inputTokensDetails;
  }

  public OutputTokensDetails getOutputTokensDetails() {
    return outputTokensDetails;
  }

  public List<Map<String, Object>> getXDetails() {
    return xDetails;
  }

  public Map<String, Object> getXTools() {
    return xTools;
  }

  public Map<String, Object> getPlugins() {
    return plugins;
  }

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

  /**
   * Input-side token details: old-generation cached_tokens and new-generation cache-write fields.
   */
  public static final class InputTokensDetails {
    @JsonProperty("cached_tokens")
    private long cachedTokens;

    @JsonProperty("cache_write_tokens")
    private long cacheWriteTokens;

    @JsonProperty("cache_write_tokens_details")
    private CacheWriteTokensDetails cacheWriteTokensDetails;

    @JsonProperty("cache_creation_input_tokens")
    private long cacheCreationInputTokens;

    @JsonProperty("cache_creation")
    private CacheCreation cacheCreation;

    @JsonProperty("text_tokens")
    private Long textTokens;

    @JsonProperty("image_tokens")
    private Long imageTokens;

    @JsonProperty("audio_tokens")
    private Long audioTokens;

    @JsonIgnore private final Map<String, Object> extra = new LinkedHashMap<>();

    public long getCachedTokens() {
      return cachedTokens;
    }

    public long getCacheWriteTokens() {
      return cacheWriteTokens;
    }

    public CacheWriteTokensDetails getCacheWriteTokensDetails() {
      return cacheWriteTokensDetails;
    }

    public long getCacheCreationInputTokens() {
      return cacheCreationInputTokens;
    }

    public CacheCreation getCacheCreation() {
      return cacheCreation;
    }

    public Long getTextTokens() {
      return textTokens;
    }

    public Long getImageTokens() {
      return imageTokens;
    }

    public Long getAudioTokens() {
      return audioTokens;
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

  /** Output-side token details: reasoning split plus optional text split. */
  public static final class OutputTokensDetails {
    @JsonProperty("reasoning_tokens")
    private long reasoningTokens;

    @JsonProperty("text_tokens")
    private Long textTokens;

    @JsonIgnore private final Map<String, Object> extra = new LinkedHashMap<>();

    public long getReasoningTokens() {
      return reasoningTokens;
    }

    public Long getTextTokens() {
      return textTokens;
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

  /** Conversation-cache creation tokens by ephemeral TTL. */
  public static final class CacheCreation {
    @JsonProperty("ephemeral_5m_input_tokens")
    private long ephemeral5mInputTokens;

    @JsonProperty("ephemeral_1h_input_tokens")
    private long ephemeral1hInputTokens;

    @JsonProperty("cache_type")
    private String cacheType;

    @JsonIgnore private final Map<String, Object> extra = new LinkedHashMap<>();

    public long getEphemeral5mInputTokens() {
      return ephemeral5mInputTokens;
    }

    public long getEphemeral1hInputTokens() {
      return ephemeral1hInputTokens;
    }

    public String getCacheType() {
      return cacheType;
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

  /** Cache-write token split by TTL (new-generation usage detail). */
  public static final class CacheWriteTokensDetails {
    @JsonProperty("ttl_1h_tokens")
    private long ttl1hTokens;

    @JsonProperty("ttl_5m_tokens")
    private long ttl5mTokens;

    @JsonIgnore private final Map<String, Object> extra = new LinkedHashMap<>();

    public long getTtl1hTokens() {
      return ttl1hTokens;
    }

    public long getTtl5mTokens() {
      return ttl5mTokens;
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
