// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Filters for {@code models().list} (ListModels); array filters ride the wire as JSON strings. */
public final class ListModelsParams {
  private final List<String> providers;
  private final List<String> capabilities;
  private final List<String> features;
  private final String language;
  private final Integer contextWindow;
  private final String name;
  private final String model;
  private final String nextToken;
  private final Integer maxResults;

  private ListModelsParams(Builder builder) {
    this.providers = builder.providers;
    this.capabilities = builder.capabilities;
    this.features = builder.features;
    this.language = builder.language;
    this.contextWindow = builder.contextWindow;
    this.name = builder.name;
    this.model = builder.model;
    this.nextToken = builder.nextToken;
    this.maxResults = builder.maxResults;
  }

  public static Builder builder() {
    return new Builder();
  }

  public Builder toBuilder() {
    return builder()
        .providers(providers)
        .capabilities(capabilities)
        .features(features)
        .language(language)
        .contextWindow(contextWindow)
        .name(name)
        .model(model)
        .nextToken(nextToken)
        .maxResults(maxResults);
  }

  public List<String> getProviders() {
    return providers;
  }

  public List<String> getCapabilities() {
    return capabilities;
  }

  public List<String> getFeatures() {
    return features;
  }

  public String getLanguage() {
    return language;
  }

  public Integer getContextWindow() {
    return contextWindow;
  }

  public String getName() {
    return name;
  }

  public String getModel() {
    return model;
  }

  public String getNextToken() {
    return nextToken;
  }

  public Integer getMaxResults() {
    return maxResults;
  }

  /** Java-name call values for the op registry; nulls are omitted there. SDK-internal. */
  public Map<String, Object> toParamMap() {
    Map<String, Object> values = new LinkedHashMap<>();
    values.put("providers", providers);
    values.put("capabilities", capabilities);
    values.put("features", features);
    values.put("language", language);
    values.put("contextWindow", contextWindow);
    values.put("name", name);
    values.put("model", model);
    values.put("nextToken", nextToken);
    values.put("maxResults", maxResults);
    return values;
  }

  public static final class Builder {
    private List<String> providers;
    private List<String> capabilities;
    private List<String> features;
    private String language;
    private Integer contextWindow;
    private String name;
    private String model;
    private String nextToken;
    private Integer maxResults;

    public Builder providers(List<String> providers) {
      this.providers = providers;
      return this;
    }

    public Builder capabilities(List<String> capabilities) {
      this.capabilities = capabilities;
      return this;
    }

    public Builder features(List<String> features) {
      this.features = features;
      return this;
    }

    public Builder language(String language) {
      this.language = language;
      return this;
    }

    public Builder contextWindow(Integer contextWindow) {
      this.contextWindow = contextWindow;
      return this;
    }

    public Builder name(String name) {
      this.name = name;
      return this;
    }

    public Builder model(String model) {
      this.model = model;
      return this;
    }

    public Builder nextToken(String nextToken) {
      this.nextToken = nextToken;
      return this;
    }

    public Builder maxResults(Integer maxResults) {
      this.maxResults = maxResults;
      return this;
    }

    public ListModelsParams build() {
      return new ListModelsParams(this);
    }
  }
}
