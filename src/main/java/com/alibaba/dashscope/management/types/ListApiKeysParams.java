// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import java.util.LinkedHashMap;
import java.util.Map;

/** Filters for {@code apiKeys().list} (ListApiKeys). */
public final class ListApiKeysParams {
  private final String nextToken;
  private final Integer maxResults;
  private final String workspaceId;
  private final Long apiKeyId;
  private final String description;
  private final String orderBy;
  private final String order;

  private ListApiKeysParams(Builder builder) {
    this.nextToken = builder.nextToken;
    this.maxResults = builder.maxResults;
    this.workspaceId = builder.workspaceId;
    this.apiKeyId = builder.apiKeyId;
    this.description = builder.description;
    this.orderBy = builder.orderBy;
    this.order = builder.order;
  }

  public static Builder builder() {
    return new Builder();
  }

  public Builder toBuilder() {
    return builder()
        .nextToken(nextToken)
        .maxResults(maxResults)
        .workspaceId(workspaceId)
        .apiKeyId(apiKeyId)
        .description(description)
        .orderBy(orderBy)
        .order(order);
  }

  public String getNextToken() {
    return nextToken;
  }

  public Integer getMaxResults() {
    return maxResults;
  }

  public String getWorkspaceId() {
    return workspaceId;
  }

  public Long getApiKeyId() {
    return apiKeyId;
  }

  public String getDescription() {
    return description;
  }

  public String getOrderBy() {
    return orderBy;
  }

  public String getOrder() {
    return order;
  }

  /** Java-name call values for the op registry; nulls are omitted there. SDK-internal. */
  public Map<String, Object> toParamMap() {
    Map<String, Object> values = new LinkedHashMap<>();
    values.put("nextToken", nextToken);
    values.put("maxResults", maxResults);
    values.put("workspaceId", workspaceId);
    values.put("apiKeyId", apiKeyId);
    values.put("description", description);
    values.put("orderBy", orderBy);
    values.put("order", order);
    return values;
  }

  public static final class Builder {
    private String nextToken;
    private Integer maxResults;
    private String workspaceId;
    private Long apiKeyId;
    private String description;
    private String orderBy;
    private String order;

    public Builder nextToken(String nextToken) {
      this.nextToken = nextToken;
      return this;
    }

    public Builder maxResults(Integer maxResults) {
      this.maxResults = maxResults;
      return this;
    }

    public Builder workspaceId(String workspaceId) {
      this.workspaceId = workspaceId;
      return this;
    }

    public Builder apiKeyId(Long apiKeyId) {
      this.apiKeyId = apiKeyId;
      return this;
    }

    public Builder description(String description) {
      this.description = description;
      return this;
    }

    public Builder orderBy(String orderBy) {
      this.orderBy = orderBy;
      return this;
    }

    public Builder order(String order) {
      this.order = order;
      return this;
    }

    public ListApiKeysParams build() {
      return new ListApiKeysParams(this);
    }
  }
}
