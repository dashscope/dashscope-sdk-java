// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import java.util.LinkedHashMap;
import java.util.Map;

/** Filters for {@code workspaces().list} (ListWorkspaces). */
public final class ListWorkspacesParams {
  private final String nextToken;
  private final Integer maxResults;
  private final String workspaceName;
  private final String workspaceId;

  private ListWorkspacesParams(Builder builder) {
    this.nextToken = builder.nextToken;
    this.maxResults = builder.maxResults;
    this.workspaceName = builder.workspaceName;
    this.workspaceId = builder.workspaceId;
  }

  public static Builder builder() {
    return new Builder();
  }

  public Builder toBuilder() {
    return builder()
        .nextToken(nextToken)
        .maxResults(maxResults)
        .workspaceName(workspaceName)
        .workspaceId(workspaceId);
  }

  public String getNextToken() {
    return nextToken;
  }

  public Integer getMaxResults() {
    return maxResults;
  }

  public String getWorkspaceName() {
    return workspaceName;
  }

  public String getWorkspaceId() {
    return workspaceId;
  }

  /** Java-name call values for the op registry; nulls are omitted there. SDK-internal. */
  public Map<String, Object> toParamMap() {
    Map<String, Object> values = new LinkedHashMap<>();
    values.put("nextToken", nextToken);
    values.put("maxResults", maxResults);
    values.put("workspaceName", workspaceName);
    values.put("workspaceId", workspaceId);
    return values;
  }

  public static final class Builder {
    private String nextToken;
    private Integer maxResults;
    private String workspaceName;
    private String workspaceId;

    public Builder nextToken(String nextToken) {
      this.nextToken = nextToken;
      return this;
    }

    public Builder maxResults(Integer maxResults) {
      this.maxResults = maxResults;
      return this;
    }

    public Builder workspaceName(String workspaceName) {
      this.workspaceName = workspaceName;
      return this;
    }

    public Builder workspaceId(String workspaceId) {
      this.workspaceId = workspaceId;
      return this;
    }

    public ListWorkspacesParams build() {
      return new ListWorkspacesParams(this);
    }
  }
}
