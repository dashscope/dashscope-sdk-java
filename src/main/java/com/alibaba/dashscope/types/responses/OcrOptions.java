// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.responses;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * OCR options: {@code task} selects the OCR pipeline; "document_parsing" raises the per-PDF page
 * limit from 10 to 50.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public final class OcrOptions {
  private String task;

  private OcrOptions(Builder b) {
    this.task = b.task;
  }

  public static Builder builder() {
    return new Builder();
  }

  public String getTask() {
    return task;
  }

  public static final class Builder {
    private String task;

    public Builder task(String task) {
      this.task = task;
      return this;
    }

    public OcrOptions build() {
      return new OcrOptions(this);
    }
  }
}
