// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.happyoyster;

import com.alibaba.dashscope.types.common.ResponseBase;

/** One entry of GET /travels; failed entries carry errorCode/errorMessage. */
public final class TravelSummary extends ResponseBase {
  private String encryptedTravelId;
  private String status;
  private Integer mode;
  private String encryptedWorldId;
  private Integer durationSec;
  private String createdAt;
  private String endedAt;
  private String errorCode;
  private String errorMessage;

  public String getEncryptedTravelId() {
    return encryptedTravelId;
  }

  public String getStatus() {
    return status;
  }

  public Integer getMode() {
    return mode;
  }

  public String getEncryptedWorldId() {
    return encryptedWorldId;
  }

  public Integer getDurationSec() {
    return durationSec;
  }

  public String getCreatedAt() {
    return createdAt;
  }

  public String getEndedAt() {
    return endedAt;
  }

  public String getErrorCode() {
    return errorCode;
  }

  public String getErrorMessage() {
    return errorMessage;
  }
}
