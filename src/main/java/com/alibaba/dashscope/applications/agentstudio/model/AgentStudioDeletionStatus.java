// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.model;

import com.alibaba.dashscope.applications.agentstudio.common.FlattenResultBase;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
public class AgentStudioDeletionStatus extends FlattenResultBase {
  @JsonProperty("id")
  private String id;

  @JsonProperty("type")
  private String type;

  public boolean isDeleted() {
    return type != null && type.contains("deleted");
  }
}
