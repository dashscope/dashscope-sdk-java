// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.param;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Builder;
import lombok.Data;
import lombok.NonNull;

@Data
@Builder
public class DeploymentResourceParam {
  public static final String TYPE_FILE = "file";

  @NonNull
  @JsonProperty("type")
  private String type;

  @NonNull
  @JsonProperty("file_id")
  private String fileId;

  @NonNull
  @JsonProperty("mount_path")
  private String mountPath;
}
