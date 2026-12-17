// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.batches;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Batch creation parameters (spec §3.5); completion_window defaults to "24h". */
public final class BatchCreateParams {
  private final String inputFileId;
  private final String endpoint;
  private final String completionWindow;
  private final Map<String, String> metadata;

  private BatchCreateParams(Builder b) {
    this.inputFileId = b.inputFileId;
    this.endpoint = b.endpoint;
    this.completionWindow = b.completionWindow == null ? "24h" : b.completionWindow;
    this.metadata =
        b.metadata == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(b.metadata));
  }

  public static Builder builder() {
    return new Builder();
  }

  public String getInputFileId() {
    return inputFileId;
  }

  public String getEndpoint() {
    return endpoint;
  }

  public String getCompletionWindow() {
    return completionWindow;
  }

  public Map<String, String> getMetadata() {
    return metadata;
  }

  public static final class Builder {
    private String inputFileId;
    private String endpoint;
    private String completionWindow;
    private Map<String, String> metadata;

    private Builder() {}

    public Builder inputFileId(String inputFileId) {
      this.inputFileId = inputFileId;
      return this;
    }

    public Builder endpoint(String endpoint) {
      this.endpoint = endpoint;
      return this;
    }

    public Builder completionWindow(String completionWindow) {
      this.completionWindow = completionWindow;
      return this;
    }

    public Builder metadata(Map<String, String> metadata) {
      this.metadata = metadata;
      return this;
    }

    public BatchCreateParams build() {
      BatchValidation.requireId(inputFileId, "input_file_id");
      BatchValidation.requireId(endpoint, "endpoint");
      BatchValidation.validateCompletionWindow(completionWindow == null ? "24h" : completionWindow);
      return new BatchCreateParams(this);
    }
  }
}
