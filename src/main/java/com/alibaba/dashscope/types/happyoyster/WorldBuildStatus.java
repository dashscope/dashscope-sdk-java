// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.happyoyster;

import com.alibaba.dashscope.types.common.ResponseBase;

/** World build progress: generating/ready/failed; firstFrame appears once ready. */
public final class WorldBuildStatus extends ResponseBase {
  private String encryptedWorldId;
  private String status;
  private String firstFrame;
  private String name;
  private Integer mode;

  public String getEncryptedWorldId() {
    return encryptedWorldId;
  }

  public String getStatus() {
    return status;
  }

  public String getFirstFrame() {
    return firstFrame;
  }

  public String getName() {
    return name;
  }

  public Integer getMode() {
    return mode;
  }
}
