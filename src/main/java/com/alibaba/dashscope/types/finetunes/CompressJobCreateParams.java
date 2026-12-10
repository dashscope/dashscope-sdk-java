// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.finetunes;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Parameters for {@code compress().jobs().create(...)} with local validation (spec §2.2): {@code
 * model} and {@code template_id} are required, {@code job_name} is at most 50 characters, {@code
 * job_description} at most 200, and {@code output_model_suffix} must be 1-8 lowercase letters or
 * digits.
 */
public final class CompressJobCreateParams {
  private final String model;
  private final String templateId;
  private final String jobName;
  private final String jobDescription;
  private final Map<String, Object> hyperParameters;
  private final List<String> customCalibrationFileIds;
  private final String outputModelSuffix;

  private CompressJobCreateParams(Builder builder) {
    this.model = builder.model;
    this.templateId = builder.templateId;
    this.jobName = builder.jobName;
    this.jobDescription = builder.jobDescription;
    this.hyperParameters = builder.hyperParameters;
    this.customCalibrationFileIds = builder.customCalibrationFileIds;
    this.outputModelSuffix = builder.outputModelSuffix;
  }

  public static Builder builder() {
    return new Builder();
  }

  public String getModel() {
    return model;
  }

  public String getTemplateId() {
    return templateId;
  }

  public String getJobName() {
    return jobName;
  }

  public String getJobDescription() {
    return jobDescription;
  }

  public Map<String, Object> getHyperParameters() {
    return hyperParameters;
  }

  public List<String> getCustomCalibrationFileIds() {
    return customCalibrationFileIds;
  }

  public String getOutputModelSuffix() {
    return outputModelSuffix;
  }

  /** Fluent builder; {@link #build()} enforces the local validation matrix. */
  public static final class Builder {
    private String model;
    private String templateId;
    private String jobName;
    private String jobDescription;
    private Map<String, Object> hyperParameters;
    private List<String> customCalibrationFileIds;
    private String outputModelSuffix;

    private Builder() {}

    public Builder model(String model) {
      this.model = model;
      return this;
    }

    public Builder templateId(String templateId) {
      this.templateId = templateId;
      return this;
    }

    public Builder jobName(String jobName) {
      this.jobName = jobName;
      return this;
    }

    public Builder jobDescription(String jobDescription) {
      this.jobDescription = jobDescription;
      return this;
    }

    public Builder hyperParameters(Map<String, Object> hyperParameters) {
      this.hyperParameters = hyperParameters;
      return this;
    }

    public Builder customCalibrationFileIds(List<String> ids) {
      this.customCalibrationFileIds = ids;
      return this;
    }

    /** A single calibration file id is wrapped into a one-element list. */
    public Builder customCalibrationFileIds(String id) {
      this.customCalibrationFileIds = id == null ? null : Collections.singletonList(id);
      return this;
    }

    public Builder outputModelSuffix(String outputModelSuffix) {
      this.outputModelSuffix = outputModelSuffix;
      return this;
    }

    public CompressJobCreateParams build() {
      if (model == null || model.isEmpty()) {
        throw new IllegalArgumentException("model is required");
      }
      if (templateId == null || templateId.isEmpty()) {
        throw new IllegalArgumentException("template_id is required");
      }
      if (jobName != null && jobName.length() > 50) {
        throw new IllegalArgumentException("job_name must be at most 50 characters");
      }
      if (jobDescription != null && jobDescription.length() > 200) {
        throw new IllegalArgumentException("job_description must be at most 200 characters");
      }
      // The server names the quantized model {base}-{suffix}-{job_id}.
      if (outputModelSuffix != null && !outputModelSuffix.matches("[a-z0-9]{1,8}")) {
        throw new IllegalArgumentException(
            "output_model_suffix must be 1-8 lowercase letters/digits");
      }
      return new CompressJobCreateParams(this);
    }
  }
}
