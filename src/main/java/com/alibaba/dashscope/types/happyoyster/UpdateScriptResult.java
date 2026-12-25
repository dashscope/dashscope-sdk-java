// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.happyoyster;

import com.alibaba.dashscope.types.common.ResponseBase;

/** Update-script acknowledgement: accepted flag plus the turn count the server applied. */
public final class UpdateScriptResult extends ResponseBase {
  private String encryptedTravelId;
  private Boolean accepted;
  private Integer turnCount;

  public String getEncryptedTravelId() {
    return encryptedTravelId;
  }

  public Boolean getAccepted() {
    return accepted;
  }

  public Integer getTurnCount() {
    return turnCount;
  }
}
