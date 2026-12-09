// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.model;

import com.alibaba.dashscope.applications.agentstudio.common.FlattenResultBase;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Map;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** A published Workflow version, including its script and input schema in list responses. */
@Data
@EqualsAndHashCode(callSuper = true)
public class DynamicWorkflow extends FlattenResultBase {
  /** Public Workflow resource type. */
  public enum Type {
    /** A reusable JavaScript Workflow definition. */
    @JsonProperty("dynamic_workflow")
    DYNAMIC_WORKFLOW
  }

  /** Publication status, independent of whether the definition is archived. */
  public enum Status {
    /** The version is published and immutable. */
    @JsonProperty("published")
    PUBLISHED
  }

  @JsonProperty("id")
  private String id;

  @JsonProperty("type")
  private Type type;

  @JsonProperty("name")
  private String name;

  @JsonProperty("description")
  private String description;

  @JsonProperty("status")
  private Status status;

  @JsonProperty("archived")
  private Boolean archived;

  @JsonProperty("version")
  private Integer version;

  @JsonProperty("script")
  private String script;

  @JsonProperty("input_schema")
  private Map<String, Object> inputSchema;

  @JsonProperty("created_at")
  private String createdAt;

  @JsonProperty("updated_at")
  private String updatedAt;
}
