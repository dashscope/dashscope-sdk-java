// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.finetunes;

/**
 * Parameters for {@code compress().jobs().list(...)}: page window plus 13 optional server-side
 * filters (spec §2.3). No local value validation — the server adjudicates filter values.
 */
public final class CompressJobListParams {
  private final int pageNo;
  private final int pageSize;
  private final String status;
  private final String model;
  private final String templateId;
  private final String quantSpec;
  private final String quantMethod;
  private final String startTime;
  private final String endTime;
  private final String jobName;
  private final String jobId;
  private final String searchKey;
  private final String selectKey;
  private final String sortBy;
  private final String sortOrder;

  private CompressJobListParams(Builder builder) {
    this.pageNo = builder.pageNo;
    this.pageSize = builder.pageSize;
    this.status = builder.status;
    this.model = builder.model;
    this.templateId = builder.templateId;
    this.quantSpec = builder.quantSpec;
    this.quantMethod = builder.quantMethod;
    this.startTime = builder.startTime;
    this.endTime = builder.endTime;
    this.jobName = builder.jobName;
    this.jobId = builder.jobId;
    this.searchKey = builder.searchKey;
    this.selectKey = builder.selectKey;
    this.sortBy = builder.sortBy;
    this.sortOrder = builder.sortOrder;
  }

  public static Builder builder() {
    return new Builder();
  }

  /** A builder pre-populated with every field of this instance. */
  public Builder toBuilder() {
    return new Builder()
        .pageNo(pageNo)
        .pageSize(pageSize)
        .status(status)
        .model(model)
        .templateId(templateId)
        .quantSpec(quantSpec)
        .quantMethod(quantMethod)
        .startTime(startTime)
        .endTime(endTime)
        .jobName(jobName)
        .jobId(jobId)
        .searchKey(searchKey)
        .selectKey(selectKey)
        .sortBy(sortBy)
        .sortOrder(sortOrder);
  }

  public int getPageNo() {
    return pageNo;
  }

  public int getPageSize() {
    return pageSize;
  }

  public String getStatus() {
    return status;
  }

  public String getModel() {
    return model;
  }

  public String getTemplateId() {
    return templateId;
  }

  public String getQuantSpec() {
    return quantSpec;
  }

  public String getQuantMethod() {
    return quantMethod;
  }

  public String getStartTime() {
    return startTime;
  }

  public String getEndTime() {
    return endTime;
  }

  public String getJobName() {
    return jobName;
  }

  public String getJobId() {
    return jobId;
  }

  public String getSearchKey() {
    return searchKey;
  }

  public String getSelectKey() {
    return selectKey;
  }

  public String getSortBy() {
    return sortBy;
  }

  public String getSortOrder() {
    return sortOrder;
  }

  /** Fluent builder; page defaults are {@code pageNo=1}, {@code pageSize=10}. */
  public static final class Builder {
    private int pageNo = 1;
    private int pageSize = 10;
    private String status;
    private String model;
    private String templateId;
    private String quantSpec;
    private String quantMethod;
    private String startTime;
    private String endTime;
    private String jobName;
    private String jobId;
    private String searchKey;
    private String selectKey;
    private String sortBy;
    private String sortOrder;

    private Builder() {}

    public Builder pageNo(int pageNo) {
      this.pageNo = pageNo;
      return this;
    }

    public Builder pageSize(int pageSize) {
      this.pageSize = pageSize;
      return this;
    }

    public Builder status(String status) {
      this.status = status;
      return this;
    }

    public Builder model(String model) {
      this.model = model;
      return this;
    }

    public Builder templateId(String templateId) {
      this.templateId = templateId;
      return this;
    }

    public Builder quantSpec(String quantSpec) {
      this.quantSpec = quantSpec;
      return this;
    }

    public Builder quantMethod(String quantMethod) {
      this.quantMethod = quantMethod;
      return this;
    }

    public Builder startTime(String startTime) {
      this.startTime = startTime;
      return this;
    }

    public Builder endTime(String endTime) {
      this.endTime = endTime;
      return this;
    }

    public Builder jobName(String jobName) {
      this.jobName = jobName;
      return this;
    }

    public Builder jobId(String jobId) {
      this.jobId = jobId;
      return this;
    }

    public Builder searchKey(String searchKey) {
      this.searchKey = searchKey;
      return this;
    }

    public Builder selectKey(String selectKey) {
      this.selectKey = selectKey;
      return this;
    }

    public Builder sortBy(String sortBy) {
      this.sortBy = sortBy;
      return this;
    }

    public Builder sortOrder(String sortOrder) {
      this.sortOrder = sortOrder;
      return this;
    }

    public CompressJobListParams build() {
      return new CompressJobListParams(this);
    }
  }
}
