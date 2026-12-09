// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.models;

import com.alibaba.dashscope.types.common.ResponseBase;
import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.List;

/**
 * One model entry (Python v2 {@code Model} parity). Returned on its own by {@code get} and nested
 * in {@link ModelList#getModels()}; the envelope is filled in on the standalone result and stays
 * empty on the nested copies, because the server reports it once per response rather than once per
 * item.
 */
public final class Model extends ResponseBase {
  @JsonProperty("model")
  private String model;

  @JsonProperty("source")
  private String source;

  @JsonProperty("provider")
  private String provider;

  // The wire field is "opensource"; the public name is spelled properly.
  @JsonProperty("opensource")
  @JsonAlias("open_source")
  private Boolean openSource;

  @JsonProperty("name")
  private String name;

  @JsonProperty("description")
  private String description;

  @JsonProperty("capabilities")
  private List<String> capabilities = new ArrayList<>();

  @JsonProperty("inference_provider")
  @JsonAlias("inferenceProvider")
  private String inferenceProvider;

  @JsonProperty("features")
  private List<String> features = new ArrayList<>();

  @JsonProperty("prices")
  private List<ModelPriceRange> prices = new ArrayList<>();

  @JsonProperty("published_time")
  @JsonAlias("publishedTime")
  private String publishedTime;

  @JsonProperty("inference_metadata")
  @JsonAlias("inferenceMetadata")
  private InferenceMetadata inferenceMetadata;

  @JsonProperty("model_info")
  @JsonAlias("modelInfo")
  private ModelInfo modelInfo;

  @JsonProperty("equivalent_snapshot")
  @JsonAlias("equivalentSnapshot")
  private String equivalentSnapshot;

  // SDK-injected query context, not per-model wire fields; service_site is a different dimension
  // from served_region (deployment site vs gateway region) and the two are never conflated.
  @JsonProperty("served_region")
  @JsonAlias("servedRegion")
  private String servedRegion;

  @JsonProperty("workspace")
  private String workspace;

  @JsonProperty("service_site")
  @JsonAlias("serviceSite")
  private String serviceSite;

  public String getModel() {
    return model;
  }

  public String getSource() {
    return source;
  }

  public String getProvider() {
    return provider;
  }

  public Boolean getOpenSource() {
    return openSource;
  }

  public String getName() {
    return name;
  }

  public String getDescription() {
    return description;
  }

  public List<String> getCapabilities() {
    return capabilities;
  }

  public String getInferenceProvider() {
    return inferenceProvider;
  }

  public List<String> getFeatures() {
    return features;
  }

  public List<ModelPriceRange> getPrices() {
    return prices;
  }

  public String getPublishedTime() {
    return publishedTime;
  }

  public InferenceMetadata getInferenceMetadata() {
    return inferenceMetadata;
  }

  public ModelInfo getModelInfo() {
    return modelInfo;
  }

  public String getEquivalentSnapshot() {
    return equivalentSnapshot;
  }

  public String getServedRegion() {
    return servedRegion;
  }

  public String getWorkspace() {
    return workspace;
  }

  public String getServiceSite() {
    return serviceSite;
  }
}
