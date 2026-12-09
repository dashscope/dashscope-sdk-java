// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.common;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

/** Base type for flattened AgentStudio results. */
@Data
public abstract class FlattenResultBase {
  /** The request if. */
  @JsonProperty("request_id")
  @JsonAlias("requestId")
  private String requestId;

  protected FlattenResultBase() {}
}
