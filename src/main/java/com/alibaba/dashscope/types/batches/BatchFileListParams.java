// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.batches;

/** List parameters for compatible-mode files (spec §3.5); limit bound is 1..2000. */
public final class BatchFileListParams {
  private final String purpose;
  private final String after;
  private final Integer limit;
  private final Long createBefore;
  private final Long createAfter;

  private BatchFileListParams(Builder b) {
    this.purpose = b.purpose;
    this.after = b.after;
    this.limit = b.limit;
    this.createBefore = b.createBefore;
    this.createAfter = b.createAfter;
  }

  public static Builder builder() {
    return new Builder();
  }

  public Builder toBuilder() {
    return new Builder()
        .purpose(purpose)
        .after(after)
        .limit(limit)
        .createBefore(createBefore)
        .createAfter(createAfter);
  }

  public String getPurpose() {
    return purpose;
  }

  public String getAfter() {
    return after;
  }

  public Integer getLimit() {
    return limit;
  }

  public Long getCreateBefore() {
    return createBefore;
  }

  public Long getCreateAfter() {
    return createAfter;
  }

  public static final class Builder {
    private String purpose;
    private String after;
    private Integer limit;
    private Long createBefore;
    private Long createAfter;

    private Builder() {}

    public Builder purpose(String purpose) {
      this.purpose = purpose;
      return this;
    }

    public Builder after(String after) {
      this.after = after;
      return this;
    }

    public Builder limit(Integer limit) {
      this.limit = limit;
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

    public BatchFileListParams build() {
      BatchValidation.validateLimit(limit, 2000, "files.list limit");
      return new BatchFileListParams(this);
    }
  }
}
