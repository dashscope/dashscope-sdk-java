// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.audio;

import com.alibaba.dashscope.types.common.ResponseBase;
import com.alibaba.dashscope.types.common.Usage;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Map;

/** Designed voice; create includes preview audio, while query need not return it. */
public final class DesignedVoice extends ResponseBase {
  @JsonProperty("voice_id")
  private String voice;

  @JsonProperty("preview_audio")
  private Map<String, Object> previewAudio;

  @JsonProperty("target_model")
  private String targetModel;

  @JsonProperty("status")
  private String status;

  @JsonProperty("gmt_create")
  private String gmtCreate;

  @JsonProperty("gmt_modified")
  private String gmtModified;

  @JsonProperty("voice_prompt")
  private String voicePrompt;

  @JsonProperty("preview_text")
  private String previewText;

  @JsonProperty("usage")
  private Usage usage;

  /** The designed voice's id (wire field {@code voice_id}). */
  public String getVoice() {
    return voice;
  }

  public Map<String, Object> getPreviewAudio() {
    return previewAudio;
  }

  public String getTargetModel() {
    return targetModel;
  }

  /** Deployment state: {@code DEPLOYING}, {@code OK} or {@code UNDEPLOYED}. */
  public String getStatus() {
    return status;
  }

  /** Server timestamp, preserved as a string without timezone conversion. */
  public String getGmtCreate() {
    return gmtCreate;
  }

  /** Server timestamp, preserved as a string without timezone conversion. */
  public String getGmtModified() {
    return gmtModified;
  }

  public String getVoicePrompt() {
    return voicePrompt;
  }

  public String getPreviewText() {
    return previewText;
  }

  /** Root usage; {@code count} is in {@link Usage#getExtra()}, or null if usage is absent. */
  public Usage getUsage() {
    return usage;
  }
}
