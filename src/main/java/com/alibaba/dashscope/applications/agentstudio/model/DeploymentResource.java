// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Map;
import lombok.Data;

@Data
public class DeploymentResource {
  @JsonProperty("type")
  private String type;

  @JsonProperty("file_id")
  private String fileId;

  @JsonProperty("mount_path")
  private String mountPath;

  @JsonProperty("memory_store_id")
  private String memoryStoreId;

  @JsonProperty("provider")
  private String provider;

  @JsonProperty("entity_id")
  private String entityId;

  @JsonProperty("project_ids")
  private List<String> projectIds;

  @JsonProperty("profile_schema")
  private String profileSchema;

  @JsonProperty("access")
  private String access;

  @JsonProperty("instructions")
  private String instructions;

  @JsonProperty("description")
  private String description;

  @JsonProperty("url")
  private String url;

  @JsonProperty("checkout")
  private Map<String, String> checkout;

  @JsonProperty("has_authorization_token")
  private Boolean hasAuthorizationToken;
}
