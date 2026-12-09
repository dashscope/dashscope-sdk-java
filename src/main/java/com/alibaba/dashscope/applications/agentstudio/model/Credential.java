// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.model;

import com.alibaba.dashscope.applications.agentstudio.common.FlattenResultBase;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Map;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
public class Credential extends FlattenResultBase {
  @JsonProperty("id")
  private String id;

  @JsonProperty("type")
  private String type;

  @JsonProperty("vault_id")
  private String vaultId;

  @JsonProperty("display_name")
  private String displayName;

  @JsonProperty("auth")
  private CredentialAuth auth;

  @JsonProperty("metadata")
  private Map<String, Object> metadata;

  @JsonProperty("archived_at")
  private String archivedAt;

  @JsonProperty("created_at")
  private String createdAt;

  @JsonProperty("updated_at")
  private String updatedAt;

  @Data
  public static class Networking {
    @JsonProperty("type")
    private String type;
  }

  @Data
  public static class CredentialAuth {
    @JsonProperty("type")
    private String type;

    @JsonProperty("token")
    private String token;

    @JsonProperty("secret_name")
    private String secretName;

    @JsonProperty("secret_value")
    private String secretValue;

    @JsonProperty("mcp_server_url")
    private String mcpServerUrl;

    @JsonProperty("access_token")
    private String accessToken;

    @JsonProperty("expires_at")
    private String expiresAt;

    @JsonProperty("refresh")
    private String refresh;

    @JsonProperty("networking")
    private Networking networking;
  }
}
