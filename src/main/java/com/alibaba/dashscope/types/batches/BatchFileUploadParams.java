// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.batches;

import java.nio.file.Path;

/** Upload parameters for the compatible-mode file sub-resource (spec §3.5). */
public final class BatchFileUploadParams {
  private final Path filePath;
  private final String purpose;

  private BatchFileUploadParams(Builder b) {
    this.filePath = b.filePath;
    this.purpose = b.purpose == null ? "batch" : b.purpose;
  }

  public static Builder builder() {
    return new Builder();
  }

  public Builder toBuilder() {
    return new Builder().filePath(filePath).purpose(purpose);
  }

  public Path getFilePath() {
    return filePath;
  }

  public String getPurpose() {
    return purpose;
  }

  public static final class Builder {
    private Path filePath;
    private String purpose;

    private Builder() {}

    public Builder filePath(Path filePath) {
      this.filePath = filePath;
      return this;
    }

    public Builder purpose(String purpose) {
      this.purpose = purpose;
      return this;
    }

    public BatchFileUploadParams build() {
      if (filePath == null) {
        throw new IllegalArgumentException("filePath must be set");
      }
      return new BatchFileUploadParams(this);
    }
  }
}
