// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.model;

import com.alibaba.dashscope.applications.agentstudio.common.FlattenResultBase;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
public class Skill extends FlattenResultBase {
  @JsonProperty("id")
  private String id;

  @JsonProperty("type")
  private String type;

  @JsonProperty("name")
  private String name;

  @JsonProperty("description")
  private String description;

  @JsonProperty("source")
  private String source;

  @JsonProperty("status")
  private String status;

  @JsonProperty("latest_version")
  private String latestVersion;

  @JsonProperty("version")
  private String version;

  @JsonProperty("file_id")
  private String fileId;

  @JsonProperty("scope")
  private Scope scope;

  @JsonProperty("created_at")
  private String createdAt;

  @JsonProperty("updated_at")
  private String updatedAt;

  @Data
  public static class Scope {
    @JsonProperty("type")
    private String type;

    @JsonProperty("id")
    private String id;
  }
}
