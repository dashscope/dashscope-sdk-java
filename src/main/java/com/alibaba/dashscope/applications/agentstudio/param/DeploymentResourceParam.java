// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.param;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Map;
import lombok.Builder;
import lombok.Data;
import lombok.NonNull;
import lombok.ToString;

@Data
@Builder
public class DeploymentResourceParam {
  /** A file uploaded to the workspace. */
  public static final String TYPE_FILE = "file";

  /** A built-in or Bailian memory store. */
  public static final String TYPE_MEMORY_STORE = "memory_store";

  /** An HTTPS Git repository. */
  public static final String TYPE_GIT_REPOSITORY = "git_repository";

  @NonNull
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

  /** Omit on update to keep the existing credential for this repository. */
  @ToString.Exclude
  @JsonProperty("authorization_token")
  private String authorizationToken;

  public static class DeploymentResourceParamBuilder {
    // Lombok's generated builder string would include the Git credential.
    @Override
    public String toString() {
      return "DeploymentResourceParamBuilder(type=" + type + ")";
    }
  }
}
