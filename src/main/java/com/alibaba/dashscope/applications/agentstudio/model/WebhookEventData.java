// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Map;
import lombok.Data;

/** Resource data carried by a webhook event envelope. */
@Data
public class WebhookEventData {
  @JsonProperty("id")
  private String id;

  @JsonProperty("type")
  private String type;

  @JsonProperty("workspace_id")
  private String workspaceId;

  @JsonProperty("session_thread_id")
  private String sessionThreadId;

  @JsonProperty("vault_id")
  private String vaultId;

  @JsonProperty("extensions")
  private Map<String, Object> extensions;
}
