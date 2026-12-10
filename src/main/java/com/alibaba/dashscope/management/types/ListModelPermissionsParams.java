// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Filters for {@code permissions().list} (ListModelPermissions). {@code workspaceId} is required;
 * {@code filter} is a flat object on the wire ({@code filter.model=...} expansion).
 */
public final class ListModelPermissionsParams {
  private final String workspaceId;
  private final Integer maxResults;
  private final String nextToken;
  private final String authorizationScope;
  private final String modelAction;
  private final Map<String, Object> filter;

  private ListModelPermissionsParams(Builder builder) {
    this.workspaceId = builder.workspaceId;
    this.maxResults = builder.maxResults;
    this.nextToken = builder.nextToken;
    this.authorizationScope = builder.authorizationScope;
    this.modelAction = builder.modelAction;
    this.filter = builder.filter;
  }

  public static Builder builder() {
    return new Builder();
  }

  public Builder toBuilder() {
    return builder()
        .workspaceId(workspaceId)
        .maxResults(maxResults)
        .nextToken(nextToken)
        .authorizationScope(authorizationScope)
        .modelAction(modelAction)
        .filter(filter);
  }

  public String getWorkspaceId() {
    return workspaceId;
  }

  public Integer getMaxResults() {
    return maxResults;
  }

  public String getNextToken() {
    return nextToken;
  }

  public String getAuthorizationScope() {
    return authorizationScope;
  }

  public String getModelAction() {
    return modelAction;
  }

  public Map<String, Object> getFilter() {
    return filter;
  }

  /** Java-name call values for the op registry; nulls are omitted there. SDK-internal. */
  public Map<String, Object> toParamMap() {
    Map<String, Object> values = new LinkedHashMap<>();
    values.put("workspaceId", workspaceId);
    values.put("maxResults", maxResults);
    values.put("nextToken", nextToken);
    values.put("authorizationScope", authorizationScope);
    values.put("modelAction", modelAction);
    values.put("filter", filter);
    return values;
  }

  public static final class Builder {
    private String workspaceId;
    private Integer maxResults;
    private String nextToken;
    private String authorizationScope;
    private String modelAction;
    private Map<String, Object> filter;

    public Builder workspaceId(String workspaceId) {
      this.workspaceId = workspaceId;
      return this;
    }

    public Builder maxResults(Integer maxResults) {
      this.maxResults = maxResults;
      return this;
    }

    public Builder nextToken(String nextToken) {
      this.nextToken = nextToken;
      return this;
    }

    public Builder authorizationScope(String authorizationScope) {
      this.authorizationScope = authorizationScope;
      return this;
    }

    public Builder modelAction(String modelAction) {
      this.modelAction = modelAction;
      return this;
    }

    public Builder filter(Map<String, Object> filter) {
      this.filter = filter;
      return this;
    }

    public ListModelPermissionsParams build() {
      return new ListModelPermissionsParams(this);
    }
  }
}
