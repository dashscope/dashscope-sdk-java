// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.audio;

import com.alibaba.dashscope.types.common.ResponseBase;
import com.alibaba.dashscope.types.common.Usage;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Map;

/** Cloned voice; query responses may omit {@code voice_id}, which remains null. */
public final class Voice extends ResponseBase {
  @JsonProperty("voice_id")
  private String voiceId;

  @JsonProperty("status")
  private String status;

  @JsonProperty("preview_audio")
  private Map<String, Object> previewAudio;

  @JsonProperty("target_model")
  private String targetModel;

  @JsonProperty("resource_link")
  private String resourceLink;

  @JsonProperty("gmt_create")
  private String gmtCreate;

  @JsonProperty("gmt_modified")
  private String gmtModified;

  @JsonProperty("usage")
  private Usage usage;

  public String getVoiceId() {
    return voiceId;
  }

  public String getStatus() {
    return status;
  }

  public Map<String, Object> getPreviewAudio() {
    return previewAudio;
  }

  public String getTargetModel() {
    return targetModel;
  }

  public String getResourceLink() {
    return resourceLink;
  }

  /** Server timestamp, preserved as a string without timezone conversion. */
  public String getGmtCreate() {
    return gmtCreate;
  }

  /** Server timestamp, preserved as a string without timezone conversion. */
  public String getGmtModified() {
    return gmtModified;
  }

  /** Root usage; {@code count} is in {@link Usage#getExtra()}, or null if usage is absent. */
  public Usage getUsage() {
    return usage;
  }
}
