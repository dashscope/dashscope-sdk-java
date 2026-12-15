// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.happyoyster;

import com.alibaba.dashscope.types.common.ResponseBase;

/** World creation acknowledgement; async=true returns immediately with status generating. */
public final class WorldCreateResult extends ResponseBase {
  private String encryptedWorldId;
  private String status;
  private String firstFrame;

  public String getEncryptedWorldId() {
    return encryptedWorldId;
  }

  public String getStatus() {
    return status;
  }

  public String getFirstFrame() {
    return firstFrame;
  }
}
