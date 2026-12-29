// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.responses;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** Server-side file search over vector stores. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public final class FileSearchTool {
  private final String type = "file_search";

  @JsonProperty("vector_store_ids")
  private List<String> vectorStoreIds;

  @JsonProperty("max_num_results")
  private Integer maxNumResults;

  private FileSearchTool(Builder b) {
    this.vectorStoreIds = b.vectorStoreIds;
    this.maxNumResults = b.maxNumResults;
  }

  public static Builder builder() {
    return new Builder();
  }

  public String getType() {
    return type;
  }

  public List<String> getVectorStoreIds() {
    return vectorStoreIds;
  }

  public Integer getMaxNumResults() {
    return maxNumResults;
  }

  public static final class Builder {
    private List<String> vectorStoreIds;
    private Integer maxNumResults;

    public Builder vectorStoreIds(List<String> vectorStoreIds) {
      this.vectorStoreIds = vectorStoreIds;
      return this;
    }

    public Builder maxNumResults(Integer maxNumResults) {
      this.maxNumResults = maxNumResults;
      return this;
    }

    public FileSearchTool build() {
      return new FileSearchTool(this);
    }
  }
}
