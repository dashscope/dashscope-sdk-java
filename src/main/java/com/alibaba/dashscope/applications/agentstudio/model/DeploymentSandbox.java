// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Snapshot settings for sessions created by a deployment. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DeploymentSandbox {
  @JsonProperty("enable_snapshot")
  private Boolean enableSnapshot;

  @JsonProperty("snapshot_persistent_seconds")
  private Long snapshotPersistentSeconds;
}
