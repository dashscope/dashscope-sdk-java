// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.model;

import com.alibaba.dashscope.applications.agentstudio.AgentStudioConstants;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Map;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

public final class Configs {
  private Configs() {}

  /**
   * The {@code model} object of an agent: the model id plus its inference parameters. Unset
   * parameters keep their server default; on update this object replaces the whole config.
   */
  @Data
  @Builder(toBuilder = true)
  @NoArgsConstructor
  @AllArgsConstructor(access = AccessLevel.PRIVATE)
  public static class ModelConfig {
    /**
     * The id-only config. A null id yields null rather than an id-less config, so an unset model
     * stays unset in the request body.
     */
    public static ModelConfig of(String id) {
      return id == null ? null : builder().id(id).build();
    }

    @JsonProperty("id")
    private String id;

    /** Console-only: the public API neither accepts nor returns it. */
    @JsonProperty("name")
    private String name;

    @JsonProperty("temperature")
    private Double temperature;

    @JsonProperty("max_tokens")
    private Integer maxTokens;

    @JsonProperty("enable_thinking")
    private Boolean enableThinking;

    @JsonProperty("thinking_budget")
    private Integer thinkingBudget;
  }

  @Data
  public static class ToolConfig {
    @JsonProperty("type")
    private String type;

    @JsonProperty("mcp_server_name")
    private String mcpServerName;

    @JsonProperty("default_config")
    private DefaultConfig defaultConfig;

    @JsonProperty("configs")
    private List<PerToolConfig> configs;

    @Data
    public static class DefaultConfig {
      @JsonProperty("enabled")
      private Boolean enabled;

      @JsonProperty("permission_policy")
      private PermissionPolicy permissionPolicy;
    }

    @Data
    public static class PerToolConfig {
      @JsonProperty("name")
      private String name;

      @JsonProperty("enabled")
      private Boolean enabled;

      @JsonProperty("permission_policy")
      private PermissionPolicy permissionPolicy;

      /**
       * Per-tool parameters, e.g. {@code knowledge_application_id} for the {@code
       * search_knowledgebases} knowledge-retrieval tool. Serialized only when set.
       */
      @JsonProperty("params")
      private Map<String, Object> params;
    }
  }

  @Data
  public static class SkillConfig {
    @JsonProperty("type")
    private String type;

    @JsonProperty("skill_id")
    private String skillId;

    @JsonProperty("version")
    private String version;
  }

  @Data
  public static class McpServerConfig {
    @JsonProperty("type")
    private String type;

    @JsonProperty("name")
    private String name;

    @JsonProperty("url")
    private String url;
  }

  /**
   * The {@code multiagent} field on an agent: {@code type} is currently always {@code
   * "coordinator"}, {@code agents} is the roster of 1-20 entries (an empty list clears it).
   */
  @Data
  public static class MultiAgentConfig {
    @JsonProperty("type")
    private String type;

    @JsonProperty("agents")
    private List<RosterEntry> agents;

    @JsonProperty("workflows")
    private WorkflowConfig workflows;

    @JsonProperty("reuse_workflows")
    private ReuseWorkflowsConfig reuseWorkflows;

    @JsonProperty("advisor")
    private AdvisorConfig advisor;

    /** Emit {@code "advisor": null} on update to clear the configured advisor. */
    @JsonIgnore private Boolean clearAdvisor = false;

    /**
     * One roster entry: {@code type} is {@code "agent"} (reference another agent by {@code id} plus
     * optional {@code version}) or {@code "self"} (a copy of the coordinator; at most one).
     */
    @Data
    public static class RosterEntry {
      @JsonProperty("type")
      private String type;

      @JsonProperty("id")
      private String id;

      @JsonProperty("version")
      private Integer version;

      @JsonProperty("name")
      private String name;

      @JsonProperty("description")
      private String description;
    }
  }

  @Data
  public static class PermissionPolicy {
    @JsonProperty("type")
    private String type;
  }

  /** Permission switch for creating or reusing Dynamic Workflows. */
  public enum WorkflowPermissionType {
    /** Allow the configured capability. */
    @JsonProperty("enabled")
    ENABLED,
    /** Disable the configured capability. */
    @JsonProperty("disabled")
    DISABLED
  }

  /** Fixed Agent or Workflow version binding; only id and version are sent. */
  @Data
  public static class WorkflowResourceReference {
    @JsonProperty("id")
    private String id;

    @JsonProperty("version")
    private Integer version;
  }

  /** Permission to use the Session's default Agent in an inline Workflow. */
  @Data
  public static class WorkflowInlineAgentsConfig {
    @JsonProperty("type")
    private WorkflowPermissionType type;
  }

  /** Inline script creation permissions; omitted settings retain server defaults. */
  @Data
  public static class WorkflowConfig {
    @JsonProperty("type")
    private WorkflowPermissionType type;

    @JsonProperty("inline_agents")
    private WorkflowInlineAgentsConfig inlineAgents;

    @JsonProperty("predefined_agents")
    private List<WorkflowResourceReference> predefinedAgents;
  }

  /** Permission to reuse the listed fixed published Workflow versions. */
  @Data
  public static class ReuseWorkflowsConfig {
    @JsonProperty("type")
    private WorkflowPermissionType type;

    @JsonProperty("workflows")
    private List<WorkflowResourceReference> workflows;
  }

  /**
   * Advisor synchronous text consultation config ({@code multiagent.advisor}). Only {@code type}
   * (currently {@code "enabled"}) and {@code model} (exact fixed model ID) are exposed.
   */
  @Data
  public static class AdvisorConfig {
    @JsonProperty("type")
    private String type;

    @JsonProperty("model")
    private String model;

    /** Build an enabled advisor config for an exact fixed model ID. */
    public static AdvisorConfig enabled(String model) {
      AdvisorConfig config = new AdvisorConfig();
      config.setType(AgentStudioConstants.AdvisorType.ENABLED);
      config.setModel(model);
      return config;
    }
  }
}
