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

  /**
   * A named tier of prices (token-range ladder). Without a ladder the gateway reports a single
   * range named {@code Default}.
   */
  public static final class ModelPriceRange {
    @JsonProperty("prices")
    private List<ModelPrice> prices = new ArrayList<>();

    @JsonProperty("range_name")
    @JsonAlias("rangeName")
    private String rangeName;

    public List<ModelPrice> getPrices() {
      return prices;
    }

    public String getRangeName() {
      return rangeName;
    }
  }

  /**
   * One price line of a model. {@code price} stays a String verbatim from the wire — no float
   * conversion, so decimal precision is never lost.
   */
  public static final class ModelPrice {
    @JsonProperty("type")
    private String type;

    @JsonProperty("price")
    private String price;

    @JsonProperty("price_unit")
    @JsonAlias("priceUnit")
    private String priceUnit;

    @JsonProperty("price_name")
    @JsonAlias("priceName")
    private String priceName;

    public String getType() {
      return type;
    }

    public String getPrice() {
      return price;
    }

    public String getPriceUnit() {
      return priceUnit;
    }

    public String getPriceName() {
      return priceName;
    }
  }

  /** Input/output modality support of a model (e.g. Text, Image, Audio). */
  public static final class InferenceMetadata {
    @JsonProperty("request_modality")
    @JsonAlias("requestModality")
    private List<String> requestModality = new ArrayList<>();

    @JsonProperty("response_modality")
    @JsonAlias("responseModality")
    private List<String> responseModality = new ArrayList<>();

    public List<String> getRequestModality() {
      return requestModality;
    }

    public List<String> getResponseModality() {
      return responseModality;
    }
  }

  /**
   * Context/token limits of a model. Every field is nullable: null means unlimited or not
   * applicable for that model.
   */
  public static final class ModelInfo {
    @JsonProperty("context_window")
    @JsonAlias("contextWindow")
    private Integer contextWindow;

    @JsonProperty("max_input_tokens")
    @JsonAlias("maxInputTokens")
    private Integer maxInputTokens;

    @JsonProperty("max_output_tokens")
    @JsonAlias("maxOutputTokens")
    private Integer maxOutputTokens;

    @JsonProperty("max_reasoning_tokens")
    @JsonAlias("maxReasoningTokens")
    private Integer maxReasoningTokens;

    @JsonProperty("reasoning_max_input_tokens")
    @JsonAlias("reasoningMaxInputTokens")
    private Integer reasoningMaxInputTokens;

    @JsonProperty("reasoning_max_output_tokens")
    @JsonAlias("reasoningMaxOutputTokens")
    private Integer reasoningMaxOutputTokens;

    public Integer getContextWindow() {
      return contextWindow;
    }

    public Integer getMaxInputTokens() {
      return maxInputTokens;
    }

    public Integer getMaxOutputTokens() {
      return maxOutputTokens;
    }

    public Integer getMaxReasoningTokens() {
      return maxReasoningTokens;
    }

    public Integer getReasoningMaxInputTokens() {
      return reasoningMaxInputTokens;
    }

    public Integer getReasoningMaxOutputTokens() {
      return reasoningMaxOutputTokens;
    }
  }
}
