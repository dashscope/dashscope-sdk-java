// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.model;

import com.alibaba.dashscope.applications.agentstudio.common.FlattenResultBase;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
public class AgentStudioFile extends FlattenResultBase {
  @JsonProperty("id")
  private String id;

  @JsonProperty("type")
  private String type;

  @JsonProperty("filename")
  private String filename;

  @JsonProperty("downloadable")
  private Boolean downloadable;

  @JsonProperty("mime_type")
  private String mimeType;

  @JsonProperty("size_bytes")
  private Long sizeBytes;

  @JsonProperty("status")
  private String status;

  @JsonProperty("created_at")
  private String createdAt;
}
