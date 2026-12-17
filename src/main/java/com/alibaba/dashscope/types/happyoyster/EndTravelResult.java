// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.happyoyster;

import com.alibaba.dashscope.types.common.ResponseBase;

/** POST /travels/end acknowledgement with final lifecycle data. */
public final class EndTravelResult extends ResponseBase {
  private String encryptedTravelId;
  private String status;
  private String errorCode;
  private String errorMessage;
  private String endedAt;
  private Integer durationSec;

  public String getEncryptedTravelId() {
    return encryptedTravelId;
  }

  public String getStatus() {
    return status;
  }

  public String getErrorCode() {
    return errorCode;
  }

  public String getErrorMessage() {
    return errorMessage;
  }

  public String getEndedAt() {
    return endedAt;
  }

  public Integer getDurationSec() {
    return durationSec;
  }
}
