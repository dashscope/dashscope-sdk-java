// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import com.alibaba.dashscope.management.SecretValue;
import com.alibaba.dashscope.types.common.ResponseBase;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.List;

/**
 * One API key entry. Even though these are read ops the gateway returns the plaintext key, so
 * {@link #getApiKeyValue()} is a {@link SecretValue}: masked in toString / JSON, plaintext only
 * through {@code getValue()}.
 */
public final class ApiKey extends ResponseBase {
  @JsonProperty("apiKeyId")
  private Long apiKeyId;

  @JsonProperty("apiKeyValue")
  private SecretValue apiKeyValue;

  @JsonProperty("auth")
  private ApiKeyAuth auth;

  @JsonProperty("createdBy")
  private String createdBy;

  @JsonProperty("description")
  private String description;

  @JsonProperty("disabled")
  private Integer disabled;

  @JsonProperty("gmtCreate")
  private Long gmtCreate;

  @JsonProperty("workspaceId")
  private String workspaceId;

  @JsonProperty("workspaceName")
  private String workspaceName;

  private ApiKey() {}

  public Long getApiKeyId() {
    return apiKeyId;
  }

  public SecretValue getApiKeyValue() {
    return apiKeyValue;
  }

  public ApiKeyAuth getAuth() {
    return auth;
  }

  public String getCreatedBy() {
    return createdBy;
  }

  public String getDescription() {
    return description;
  }

  public Integer getDisabled() {
    return disabled;
  }

  public Long getGmtCreate() {
    return gmtCreate;
  }

  public String getWorkspaceId() {
    return workspaceId;
  }

  public String getWorkspaceName() {
    return workspaceName;
  }

  /** Auth restrictions attached to an API key. */
  public static final class ApiKeyAuth {
    @JsonProperty("accessIps")
    private List<String> accessIps = new ArrayList<>();

    @JsonProperty("modelAccessScope")
    private ModelAccessScope modelAccessScope;

    @JsonProperty("type")
    private String type;

    private ApiKeyAuth() {}

    public List<String> getAccessIps() {
      return accessIps;
    }

    public ModelAccessScope getModelAccessScope() {
      return modelAccessScope;
    }

    public String getType() {
      return type;
    }
  }

  /** Which models an API key may call. */
  public static final class ModelAccessScope {
    @JsonProperty("accessibleModels")
    private List<String> accessibleModels = new ArrayList<>();

    @JsonProperty("allowAllModels")
    private Boolean allowAllModels;

    private ModelAccessScope() {}

    public List<String> getAccessibleModels() {
      return accessibleModels;
    }

    public Boolean getAllowAllModels() {
      return allowAllModels;
    }
  }
}
