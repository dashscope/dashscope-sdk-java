// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.List;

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
}
