// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Request/response modality metadata; shapes vary by model, kept as plain JSON values. */
public final class InferenceMetadata {
  @JsonProperty("requestModality")
  private Object requestModality;

  @JsonProperty("responseModality")
  private Object responseModality;

  private InferenceMetadata() {}

  public Object getRequestModality() {
    return requestModality;
  }

  public Object getResponseModality() {
    return responseModality;
  }
}
