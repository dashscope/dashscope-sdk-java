// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** One management model entry (distinct from the inference-surface {@code types.models.Model}). */
public final class ManagementModel {
  @JsonProperty("model")
  private String model;

  @JsonProperty("name")
  private String name;

  @JsonProperty("description")
  private String description;

  @JsonProperty("features")
  private List<String> features = new ArrayList<>();

  @JsonProperty("inferenceMetadata")
  private InferenceMetadata inferenceMetadata;

  @JsonProperty("prices")
  private List<Price> prices = new ArrayList<>();

  @JsonProperty("publishedTime")
  private Object publishedTime;

  @JsonProperty("modelInfo")
  private ModelInfo modelInfo;

  @JsonProperty("provider")
  private String provider;

  @JsonProperty("capabilities")
  private List<String> capabilities = new ArrayList<>();

  private ManagementModel() {}

  public String getModel() {
    return model;
  }

  public String getName() {
    return name;
  }

  public String getDescription() {
    return description;
  }

  public List<String> getFeatures() {
    return features;
  }

  public InferenceMetadata getInferenceMetadata() {
    return inferenceMetadata;
  }

  public List<Price> getPrices() {
    return prices;
  }

  public Object getPublishedTime() {
    return publishedTime;
  }

  public ModelInfo getModelInfo() {
    return modelInfo;
  }

  public String getProvider() {
    return provider;
  }

  public List<String> getCapabilities() {
    return capabilities;
  }

  /** Request/response modality metadata; shapes vary by model, kept as plain JSON values. */
  public static final class InferenceMetadata {
    @JsonProperty("requestModality")
    private Object requestModality;

    @JsonProperty("responseModality")
    private Object responseModality;

    private InferenceMetadata() {}

    public Object getRequestModality() {
      return requestModality;
    }

    public Object getResponseModality() {
      return responseModality;
    }
  }

  /**
   * A model price entry. Fields vary by provider, so every wire field lands in {@link #getExtras()}
   * instead of being dropped.
   */
  public static final class Price {
    private final Map<String, Object> extras = new LinkedHashMap<>();

    private Price() {}

    @JsonAnySetter
    private void put(String name, Object value) {
      extras.put(name, value);
    }

    @JsonAnyGetter
    public Map<String, Object> getExtras() {
      return Collections.unmodifiableMap(extras);
    }
  }

  /** Token-window limits of a management model entry. */
  public static final class ModelInfo {
    @JsonProperty("contextWindow")
    private Long contextWindow;

    @JsonProperty("maxInputTokens")
    private Long maxInputTokens;

    @JsonProperty("maxOutputTokens")
    private Long maxOutputTokens;

    @JsonProperty("maxReasoningTokens")
    private Long maxReasoningTokens;

    @JsonProperty("reasoningMaxInputTokens")
    private Long reasoningMaxInputTokens;

    @JsonProperty("reasoningMaxOutputTokens")
    private Long reasoningMaxOutputTokens;

    private ModelInfo() {}

    public Long getContextWindow() {
      return contextWindow;
    }

    public Long getMaxInputTokens() {
      return maxInputTokens;
    }

    public Long getMaxOutputTokens() {
      return maxOutputTokens;
    }

    public Long getMaxReasoningTokens() {
      return maxReasoningTokens;
    }

    public Long getReasoningMaxInputTokens() {
      return reasoningMaxInputTokens;
    }

    public Long getReasoningMaxOutputTokens() {
      return reasoningMaxOutputTokens;
    }
  }
}
