// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.happyoyster;

import com.alibaba.dashscope.types.common.ResponseBase;

/** Instruct acknowledgement: accepted=false means the instruction was dropped server-side. */
public final class InstructResult extends ResponseBase {
  private String encryptedTravelId;
  private String content;
  private Boolean accepted;

  public String getEncryptedTravelId() {
    return encryptedTravelId;
  }

  public String getContent() {
    return content;
  }

  public Boolean getAccepted() {
    return accepted;
  }
}
