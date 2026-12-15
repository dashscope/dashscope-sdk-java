// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.model;

import com.alibaba.dashscope.applications.agentstudio.common.FlattenResultBase;
import com.alibaba.dashscope.applications.agentstudio.model.Configs.ModelConfig;
import com.alibaba.dashscope.applications.agentstudio.model.Configs.MultiAgentConfig;
import com.alibaba.dashscope.applications.agentstudio.model.Configs.ToolConfig;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.Map;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
public class Session extends FlattenResultBase {
  @JsonProperty("id")
  private String id;

  @JsonProperty("type")
  private String type;

  @JsonProperty("title")
  private String title;

  @JsonProperty("agent")
  private SessionAgent agent;

  @JsonProperty("environment_id")
  private String environmentId;

  @JsonProperty("status")
  private String status;

  @JsonProperty("stop_reason")
  private StopReason stopReason;

  @JsonProperty("capabilities")
  private SessionCapabilities capabilities;

  @JsonProperty("resources")
  private List<JsonObject> resources;

  @JsonProperty("metadata")
  private Map<String, String> metadata;

  @JsonProperty("vault_ids")
  private List<String> vaultIds;

  @JsonProperty("environment_variables")
  private Map<String, String> environmentVariables;

  @JsonProperty("mcp_configs")
  private List<Map<String, Object>> mcpConfigs;

  @JsonProperty("stats")
  private Stats stats;

  @JsonProperty("usage")
  private Usage usage;

  @JsonProperty("archived_at")
  private String archivedAt;

  @JsonProperty("created_at")
  private String createdAt;

  @JsonProperty("updated_at")
  private String updatedAt;

  public String getAgentId() {
    if (agent != null) return agent.getId();
    return null;
  }

  public Integer getAgentVersion() {
    if (agent != null) return agent.getVersion();
    return null;
  }

  @Data
  public static class SessionAgent {
    @JsonProperty("id")
    private String id;

    @JsonProperty("type")
    private String type;

    @JsonProperty("version")
    private Integer version;

    @JsonProperty("name")
    private String name;

    @JsonProperty("description")
    private String description;

    @JsonProperty("model")
    private ModelConfig model;

    @JsonProperty("system")
    private String system;

    @JsonProperty("tools")
    private List<ToolConfig> tools;

    @JsonProperty("multiagent")
    private MultiAgentConfig multiagent;
  }

  /** Frozen runtime capabilities snapshot on a Session. */
  @Data
  public static class SessionCapabilities {
    @JsonProperty("advisor")
    private AdvisorCapability advisor;
  }

  /** Frozen Advisor capability state on a Session. */
  @Data
  public static class AdvisorCapability {
    @JsonProperty("configured")
    private Boolean configured;

    @JsonProperty("enabled")
    private Boolean enabled;

    @JsonProperty("reason")
    private String reason;
  }

  @Data
  public static class StopReason {
    @JsonProperty("type")
    private String type;

    @JsonProperty("pending_batch_id")
    private String pendingBatchId;

    @JsonProperty("pending_call_ids")
    private List<String> pendingCallIds;
  }

  /**
   * A resource mounted into a session. Fields depend on {@code type}: {@code file} carries {@code
   * fileId}/{@code mountPath}; {@code memory_store} carries {@code memoryStoreId}/{@code
   * access}/{@code instructions}/{@code name}/{@code description} and — when {@code provider} is
   * {@code agentstudio_memory} — {@code entityId}/{@code projectIds}/{@code profileSchema} (Bailian
   * memory mounts carry no mount path); {@code oss} carries {@code region}/{@code bucket}/{@code
   * ossPath}/{@code mountPath}/{@code access}. {@code provider} values are not validated so
   * historical responses stay readable. Memory and OSS mounts are create-only.
   */
  @Data
  @EqualsAndHashCode(callSuper = true)
  public static class SessionResource extends FlattenResultBase {
    @JsonProperty("id")
    private String id;

    @JsonProperty("type")
    private String type;

    @JsonProperty("file_id")
    private String fileId;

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

    @JsonProperty("name")
    private String name;

    @JsonProperty("description")
    private String description;

    @JsonProperty("mount_path")
    private String mountPath;

    @JsonProperty("region")
    private String region;

    @JsonProperty("bucket")
    private String bucket;

    @JsonProperty("oss_path")
    private String ossPath;

    @JsonProperty("created_at")
    private String createdAt;

    @JsonProperty("updated_at")
    private String updatedAt;
  }

  @Data
  @EqualsAndHashCode(callSuper = true)
  public static class SessionThread extends FlattenResultBase {
    @JsonProperty("id")
    private String id;

    @JsonProperty("type")
    private String type;

    @JsonProperty("session_id")
    private String sessionId;

    @JsonProperty("parent_thread_id")
    private String parentThreadId;

    @JsonProperty("agent")
    private Map<String, Object> agent;

    @JsonProperty("status")
    private String status;

    @JsonProperty("created_at")
    private String createdAt;

    @JsonProperty("updated_at")
    private String updatedAt;

    @JsonProperty("archived_at")
    private String archivedAt;
  }

  @Data
  public static class Usage {
    @JsonProperty("input_tokens")
    private Long inputTokens;

    @JsonProperty("output_tokens")
    private Long outputTokens;

    @JsonProperty("cache_creation_input_tokens")
    private Long cacheCreationInputTokens;

    @JsonProperty("cache_read_input_tokens")
    private Long cacheReadInputTokens;

    @JsonProperty("cache_creation")
    private Long cacheCreation;

    @JsonProperty("speed")
    private Double speed;
  }

  @Data
  public static class Stats {
    @JsonProperty("active_seconds")
    private Double activeSeconds;

    @JsonProperty("duration_seconds")
    private Double durationSeconds;
  }
}
