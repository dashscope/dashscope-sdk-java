// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.models;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.List;

/** Input/output modality support of a model (e.g. Text, Image, Audio). */
public final class InferenceMetadata {
  @JsonProperty("request_modality")
  @JsonAlias("requestModality")
  private List<String> requestModality = new ArrayList<>();

  @JsonProperty("response_modality")
  @JsonAlias("responseModality")
  private List<String> responseModality = new ArrayList<>();

  public List<String> getRequestModality() {
    return requestModality;
  }

  public List<String> getResponseModality() {
    return responseModality;
  }
}
