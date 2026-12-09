// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

@Data
public class DeploymentResource {
  @JsonProperty("type")
  private String type;

  @JsonProperty("file_id")
  private String fileId;

  @JsonProperty("mount_path")
  private String mountPath;
}
