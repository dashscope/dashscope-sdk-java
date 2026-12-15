// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.videos;

import com.alibaba.dashscope.types.common.ResponseBase;
import com.fasterxml.jackson.annotation.JsonProperty;

/** Result of {@code videos().faceDetect}: the wan2.2-s2v input-image check answer. */
public final class FaceDetectResult extends ResponseBase {
  @JsonProperty("check_pass")
  private Boolean checkPass;

  @JsonProperty private Boolean humanoid;

  /** true when the image satisfies the wan2.2-s2v portrait requirements. */
  public Boolean getCheckPass() {
    return checkPass;
  }

  /** true when a humanoid was detected; null when absent from the answer. */
  public Boolean getHumanoid() {
    return humanoid;
  }
}
