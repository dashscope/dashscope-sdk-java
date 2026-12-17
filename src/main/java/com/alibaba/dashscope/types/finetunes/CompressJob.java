// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.finetunes;

import com.alibaba.dashscope.types.common.ResponseBase;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Map;

/**
 * One model-compression (quantization) job. The same type comes back from {@code create} / {@code
 * get} / {@code wait} and is nested in {@link CompressJobList#getJobs()}, so there is one shape to
 * learn.
 */
public final class CompressJob extends ResponseBase {
  public static final String SUCCEEDED = FineTune.SUCCEEDED;
  public static final String FAILED = FineTune.FAILED;
  public static final String CANCELED = FineTune.CANCELED;

  @JsonProperty("job_id")
  private String jobId;

  @JsonProperty("job_name")
  private String jobName;

  @JsonProperty("job_description")
  private String jobDescription;

  @JsonProperty("status")
  private String status;

  @JsonProperty("model")
  private String model;

  @JsonProperty("base_model")
  private String baseModel;

  @JsonProperty("template_id")
  private String templateId;

  @JsonProperty("template_name")
  private String templateName;

  @JsonProperty("template_description")
  private String templateDescription;

  @JsonProperty("training_type")
  private String trainingType;

  @JsonProperty("compress_type")
  private String compressType;

  @JsonProperty("hyper_parameters")
  private Map<String, Object> hyperParameters;

  @JsonProperty("custom_calibration_file_ids")
  private List<String> customCalibrationFileIds;

  @JsonProperty("quantized_output")
  private String quantizedOutput;

  @JsonProperty("create_time")
  private String createTime;

  @JsonProperty("start_time")
  private String startTime;

  @JsonProperty("end_time")
  private String endTime;

  @JsonProperty("error")
  private Error error;

  @JsonProperty("group")
  private String group;

  /** GPU seconds consumed; reported for SUCCEEDED/CANCELED jobs only. */
  @JsonProperty("usage")
  private Integer usage;

  public String getJobId() {
    return jobId;
  }

  public String getJobName() {
    return jobName;
  }

  public String getJobDescription() {
    return jobDescription;
  }

  public String getStatus() {
    return status;
  }

  public String getModel() {
    return model;
  }

  public String getBaseModel() {
    return baseModel;
  }

  public String getTemplateId() {
    return templateId;
  }

  public String getTemplateName() {
    return templateName;
  }

  public String getTemplateDescription() {
    return templateDescription;
  }

  public String getTrainingType() {
    return trainingType;
  }

  public String getCompressType() {
    return compressType;
  }

  public Map<String, Object> getHyperParameters() {
    return hyperParameters;
  }

  public List<String> getCustomCalibrationFileIds() {
    return customCalibrationFileIds;
  }

  public String getQuantizedOutput() {
    return quantizedOutput;
  }

  public String getCreateTime() {
    return createTime;
  }

  public String getStartTime() {
    return startTime;
  }

  public String getEndTime() {
    return endTime;
  }

  public Error getError() {
    return error;
  }

  public String getGroup() {
    return group;
  }

  public Integer getUsage() {
    return usage;
  }

  /** The async-task plane spells the same identifier {@code taskId}. */
  public String getTaskId() {
    return jobId;
  }

  public boolean isSucceeded() {
    return SUCCEEDED.equals(status);
  }

  /** Terminal: SUCCEEDED / FAILED / CANCELED (uppercase native Job statuses, not batch's). */
  public boolean isFinished() {
    return SUCCEEDED.equals(status) || FAILED.equals(status) || CANCELED.equals(status);
  }

  /** The {@code error} object a failed compress job carries alongside the response envelope. */
  public static final class Error {
    @JsonProperty("code")
    private String code;

    @JsonProperty("message")
    private String message;

    public String getCode() {
      return code;
    }

    public String getMessage() {
      return message;
    }
  }
}
