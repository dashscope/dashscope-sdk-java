// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.batches;

import java.util.Arrays;
import java.util.List;

/**
 * Batch list parameters (spec §3.5): limit bound is 1..100 (default 20, distinct from the files
 * bound); input_file_ids accepts a CSV string or a list (≤20) and goes on the wire as a CSV join.
 */
public final class BatchListParams {
  private final String after;
  private final Integer limit;
  private final String dsName;
  private final String inputFileIds;
  private final String status;
  private final Long createBefore;
  private final Long createAfter;

  private BatchListParams(Builder b) {
    this.after = b.after;
    this.limit = b.limit == null ? Integer.valueOf(20) : b.limit;
    this.dsName = b.dsName;
    this.inputFileIds = b.inputFileIds;
    this.status = b.status;
    this.createBefore = b.createBefore;
    this.createAfter = b.createAfter;
  }

  public static Builder builder() {
    return new Builder();
  }

  public String getAfter() {
    return after;
  }

  public Integer getLimit() {
    return limit;
  }

  public String getDsName() {
    return dsName;
  }

  public String getInputFileIds() {
    return inputFileIds;
  }

  public String getStatus() {
    return status;
  }

  public Long getCreateBefore() {
    return createBefore;
  }

  public Long getCreateAfter() {
    return createAfter;
  }

  public static final class Builder {
    private String after;
    private Integer limit;
    private String dsName;
    private String inputFileIds;
    private String status;
    private Long createBefore;
    private Long createAfter;

    private Builder() {}

    public Builder after(String after) {
      this.after = after;
      return this;
    }

    public Builder limit(Integer limit) {
      this.limit = limit;
      return this;
    }

    public Builder dsName(String dsName) {
      this.dsName = dsName;
      return this;
    }

    public Builder inputFileIds(String csv) {
      this.inputFileIds = csv;
      return this;
    }

    public Builder inputFileIds(List<String> ids) {
      this.inputFileIds = BatchValidation.joinCsv(ids, 20, "input_file_ids");
      return this;
    }

    public Builder status(String csv) {
      this.status = csv;
      return this;
    }

    public Builder status(List<String> statuses) {
      this.status = String.join(",", statuses);
      return this;
    }

    public Builder createBefore(Long createBefore) {
      this.createBefore = createBefore;
      return this;
    }

    public Builder createAfter(Long createAfter) {
      this.createAfter = createAfter;
      return this;
    }

    public BatchListParams build() {
      BatchValidation.validateLimit(limit, 100, "batches.list limit");
      if (inputFileIds != null) {
        BatchValidation.joinCsv(Arrays.asList(inputFileIds.split(",", -1)), 20, "input_file_ids");
      }
      return new BatchListParams(this);
    }
  }
}
