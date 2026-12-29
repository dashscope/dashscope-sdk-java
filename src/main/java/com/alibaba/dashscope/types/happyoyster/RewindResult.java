// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.happyoyster;

import com.alibaba.dashscope.types.common.ResponseBase;

/** Rewind acknowledgement: the server may clamp the requested second to a keyframe boundary. */
public final class RewindResult extends ResponseBase {
  private String encryptedTravelId;
  private String status;
  private Double resumedAtSec;
  private Double actualRewindToSec;

  public String getEncryptedTravelId() {
    return encryptedTravelId;
  }

  public String getStatus() {
    return status;
  }

  public Double getResumedAtSec() {
    return resumedAtSec;
  }

  public Double getActualRewindToSec() {
    return actualRewindToSec;
  }
}
