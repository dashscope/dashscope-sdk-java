// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.models;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Server-side filters for {@code models().list} / {@code iter} / {@code listAll}. All filters are
 * executed by the gateway; array filters ride the wire as repeated query keys. Unset fields stay
 * null (list defaults page 1 / size 10; iter defaults size 100). The singular {@code provider} is a
 * convenience folded into {@code providers} (deduplicated) by the service.
 */
public final class ModelsListParams {
  private final Integer pageNo;
  private final Integer pageSize;
  private final String name;
  private final String model;
  private final String language;
  private final Integer contextWindow;
  private final String serviceSite;
  private final String provider;
  private final List<String> providers;
  private final List<String> inferenceProviders;
  private final List<String> capabilities;
  private final List<String> features;
  private final List<String> supports;
  private final List<String> deploymentMethods;
  private final List<String> deploymentPtuServiceTiers;

  private ModelsListParams(Builder b) {
    this.pageNo = b.pageNo;
    this.pageSize = b.pageSize;
    this.name = b.name;
    this.model = b.model;
    this.language = b.language;
    this.contextWindow = b.contextWindow;
    this.serviceSite = b.serviceSite;
    this.provider = b.provider;
    this.providers = b.providers;
    this.inferenceProviders = b.inferenceProviders;
    this.capabilities = b.capabilities;
    this.features = b.features;
    this.supports = b.supports;
    this.deploymentMethods = b.deploymentMethods;
    this.deploymentPtuServiceTiers = b.deploymentPtuServiceTiers;
  }

  public static Builder builder() {
    return new Builder();
  }

  public Builder toBuilder() {
    return builder()
        .pageNo(pageNo)
        .pageSize(pageSize)
        .name(name)
        .model(model)
        .language(language)
        .contextWindow(contextWindow)
        .serviceSite(serviceSite)
        .provider(provider)
        .providers(providers)
        .inferenceProviders(inferenceProviders)
        .capabilities(capabilities)
        .features(features)
        .supports(supports)
        .deploymentMethods(deploymentMethods)
        .deploymentPtuServiceTiers(deploymentPtuServiceTiers);
  }

  public Integer getPageNo() {
    return pageNo;
  }

  public Integer getPageSize() {
    return pageSize;
  }

  public String getName() {
    return name;
  }

  public String getModel() {
    return model;
  }

  public String getLanguage() {
    return language;
  }

  public Integer getContextWindow() {
    return contextWindow;
  }

  public String getServiceSite() {
    return serviceSite;
  }

  public String getProvider() {
    return provider;
  }

  public List<String> getProviders() {
    return providers;
  }

  public List<String> getInferenceProviders() {
    return inferenceProviders;
  }

  public List<String> getCapabilities() {
    return capabilities;
  }

  public List<String> getFeatures() {
    return features;
  }

  public List<String> getSupports() {
    return supports;
  }

  public List<String> getDeploymentMethods() {
    return deploymentMethods;
  }

  public List<String> getDeploymentPtuServiceTiers() {
    return deploymentPtuServiceTiers;
  }

  public static final class Builder {
    private Integer pageNo;
    private Integer pageSize;
    private String name;
    private String model;
    private String language;
    private Integer contextWindow;
    private String serviceSite;
    private String provider;
    private List<String> providers;
    private List<String> inferenceProviders;
    private List<String> capabilities;
    private List<String> features;
    private List<String> supports;
    private List<String> deploymentMethods;
    private List<String> deploymentPtuServiceTiers;

    private Builder() {}

    public Builder pageNo(Integer pageNo) {
      this.pageNo = pageNo;
      return this;
    }

    public Builder pageSize(Integer pageSize) {
      this.pageSize = pageSize;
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

    public Builder language(String language) {
      this.language = language;
      return this;
    }

    public Builder contextWindow(Integer contextWindow) {
      this.contextWindow = contextWindow;
      return this;
    }

    public Builder serviceSite(String serviceSite) {
      this.serviceSite = serviceSite;
      return this;
    }

    public Builder provider(String provider) {
      this.provider = provider;
      return this;
    }

    public Builder providers(List<String> providers) {
      this.providers = copy(providers);
      return this;
    }

    public Builder inferenceProviders(List<String> inferenceProviders) {
      this.inferenceProviders = copy(inferenceProviders);
      return this;
    }

    public Builder capabilities(List<String> capabilities) {
      this.capabilities = copy(capabilities);
      return this;
    }

    public Builder features(List<String> features) {
      this.features = copy(features);
      return this;
    }

    public Builder supports(List<String> supports) {
      this.supports = copy(supports);
      return this;
    }

    public Builder deploymentMethods(List<String> deploymentMethods) {
      this.deploymentMethods = copy(deploymentMethods);
      return this;
    }

    public Builder deploymentPtuServiceTiers(List<String> deploymentPtuServiceTiers) {
      this.deploymentPtuServiceTiers = copy(deploymentPtuServiceTiers);
      return this;
    }

    public ModelsListParams build() {
      return new ModelsListParams(this);
    }

    private static List<String> copy(List<String> values) {
      return values == null ? null : Collections.unmodifiableList(new ArrayList<>(values));
    }
  }
}
