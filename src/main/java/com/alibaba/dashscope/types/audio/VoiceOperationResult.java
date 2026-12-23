// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.audio;

import com.alibaba.dashscope.types.common.ResponseBase;
import com.alibaba.dashscope.types.common.Usage;
import com.fasterxml.jackson.annotation.JsonProperty;

/** Audio customization mutation result; successful {@code output} is empty, not a job status. */
public final class VoiceOperationResult extends ResponseBase {
  @JsonProperty("usage")
  private Usage usage;

  /** Root usage; {@code count} is in {@link Usage#getExtra()}, or null if usage is absent. */
  public Usage getUsage() {
    return usage;
  }
}
