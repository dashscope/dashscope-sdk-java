// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.finetunes;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/**
 * One quantization template offered for a custom model. The wire field is {@code description}, not
 * {@code template_description} (spec §2.1).
 */
public final class CompressTemplate {
  @JsonProperty("template_id")
  private String templateId;

  @JsonProperty("template_name")
  private String templateName;

  @JsonProperty("description")
  private String description;

  @JsonProperty("compress_type")
  private String compressType;

  @JsonProperty("hyper_parameters")
  private List<HyperParameter> hyperParameters;

  public String getTemplateId() {
    return templateId;
  }

  public String getTemplateName() {
    return templateName;
  }

  public String getDescription() {
    return description;
  }

  public String getCompressType() {
    return compressType;
  }

  public List<HyperParameter> getHyperParameters() {
    return hyperParameters;
  }

  /**
   * One tunable knob a compress template exposes. Note {@code defaultValue} is camelCase on the
   * wire amid snake_case siblings (spec §2.1).
   */
  public static final class HyperParameter {
    @JsonProperty("name")
    private String name;

    @JsonProperty("type")
    private String type;

    @JsonProperty("display_name")
    private String displayName;

    @JsonProperty("description")
    private String description;

    @JsonProperty("defaultValue")
    private String defaultValue;

    @JsonProperty("recommend_value")
    private String recommendValue;

    @JsonProperty("required")
    private Boolean required;

    @JsonProperty("support_values")
    private List<String> supportValues;

    @JsonProperty("data_range")
    private List<String> dataRange;

    @JsonProperty("step")
    private Integer step;

    public String getName() {
      return name;
    }

    public String getType() {
      return type;
    }

    public String getDisplayName() {
      return displayName;
    }

    public String getDescription() {
      return description;
    }

    public String getDefaultValue() {
      return defaultValue;
    }

    public String getRecommendValue() {
      return recommendValue;
    }

    public Boolean getRequired() {
      return required;
    }

    public List<String> getSupportValues() {
      return supportValues;
    }

    public List<String> getDataRange() {
      return dataRange;
    }

    public Integer getStep() {
      return step;
    }
  }
}
