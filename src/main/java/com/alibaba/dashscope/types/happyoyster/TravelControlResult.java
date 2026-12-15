// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.happyoyster;

import com.alibaba.dashscope.types.common.ResponseBase;

/** Pause/resume acknowledgement: the travel id and its new status. */
public final class TravelControlResult extends ResponseBase {
  private String encryptedTravelId;
  private String status;

  public String getEncryptedTravelId() {
    return encryptedTravelId;
  }

  public String getStatus() {
    return status;
  }
}
