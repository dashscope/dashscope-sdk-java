// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.finetunes;

import com.alibaba.dashscope.types.common.ResponseBase;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The compress template catalog (spec §1.3/§2.1): base models that support quantization plus the
 * custom models with their per-model templates. Not paginated.
 */
public final class CompressTemplateList extends ResponseBase {
  private final List<String> baseModels;

  private final List<CustomModel> customModels;

  public CompressTemplateList(List<String> baseModels, List<CustomModel> customModels) {
    this.baseModels =
        baseModels == null
            ? Collections.emptyList()
            : Collections.unmodifiableList(new ArrayList<>(baseModels));
    this.customModels =
        customModels == null
            ? Collections.emptyList()
            : Collections.unmodifiableList(new ArrayList<>(customModels));
  }

  public List<String> getBaseModels() {
    return baseModels;
  }

  public List<CustomModel> getCustomModels() {
    return customModels;
  }

  /** Every template across all custom models, flattened for convenience. */
  public List<CompressTemplate> getTemplates() {
    List<CompressTemplate> out = new ArrayList<>();
    for (CustomModel m : customModels) {
      if (m.getTemplates() != null) {
        out.addAll(m.getTemplates());
      }
    }
    return out;
  }

  /** A quantizable custom (full-parameter fine-tuned) model and the templates offered for it. */
  public static final class CustomModel {
    @JsonProperty("model")
    private String model;

    @JsonProperty("model_name")
    private String modelName;

    @JsonProperty("base_model")
    private String baseModel;

    @JsonProperty("templates")
    private List<CompressTemplate> templates;

    public String getModel() {
      return model;
    }

    public String getModelName() {
      return modelName;
    }

    public String getBaseModel() {
      return baseModel;
    }

    public List<CompressTemplate> getTemplates() {
      return templates;
    }
  }
}
