// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import java.util.LinkedHashMap;
import java.util.Map;

/** Filters for {@code limits().list} (ListModelLimits). */
public final class ListModelLimitsParams {
  private final String workspaceId;
  private final String name;
  private final String model;
  private final String nextToken;
  private final Integer maxResults;

  private ListModelLimitsParams(Builder builder) {
    this.workspaceId = builder.workspaceId;
    this.name = builder.name;
    this.model = builder.model;
    this.nextToken = builder.nextToken;
    this.maxResults = builder.maxResults;
  }

  public static Builder builder() {
    return new Builder();
  }

  public Builder toBuilder() {
    return builder()
        .workspaceId(workspaceId)
        .name(name)
        .model(model)
        .nextToken(nextToken)
        .maxResults(maxResults);
  }

  public String getWorkspaceId() {
    return workspaceId;
  }

  public String getName() {
    return name;
  }

  public String getModel() {
    return model;
  }

  public String getNextToken() {
    return nextToken;
  }

  public Integer getMaxResults() {
    return maxResults;
  }

  /** Java-name call values for the op registry; nulls are omitted there. SDK-internal. */
  public Map<String, Object> toParamMap() {
    Map<String, Object> values = new LinkedHashMap<>();
    values.put("workspaceId", workspaceId);
    values.put("name", name);
    values.put("model", model);
    values.put("nextToken", nextToken);
    values.put("maxResults", maxResults);
    return values;
  }

  public static final class Builder {
    private String workspaceId;
    private String name;
    private String model;
    private String nextToken;
    private Integer maxResults;

    public Builder workspaceId(String workspaceId) {
      this.workspaceId = workspaceId;
      return this;
    }

    public Builder name(String name) {
      this.name = name;
      return this;
    }

    public Builder model(String model) {
      this.model = model;
      return this;
    }

    public Builder nextToken(String nextToken) {
      this.nextToken = nextToken;
      return this;
    }

    public Builder maxResults(Integer maxResults) {
      this.maxResults = maxResults;
      return this;
    }

    public ListModelLimitsParams build() {
      return new ListModelLimitsParams(this);
    }
  }
}
