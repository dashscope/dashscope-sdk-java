// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.audio;

import com.alibaba.dashscope.types.common.ResponseBase;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Map;

/**
 * One designed voice; its id field is {@code voice_id} on the wire. Status is DEPLOYING (under
 * review), OK (usable) or UNDEPLOYED (rejected).
 */
public final class DesignedVoice extends ResponseBase {
  @JsonProperty("voice_id")
  private String voiceId;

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

  /** The designed voice's id (wire field {@code voice_id}). */
  public String getVoiceId() {
    return voiceId;
  }

  /**
   * @deprecated Use {@link #getVoiceId()}.
   */
  @Deprecated
  @JsonIgnore
  public String getVoice() {
    return getVoiceId();
  }

  /**
   * @deprecated The voice-design response has no language field; use {@code language_hints} on
   *     {@link VoiceDesignCreateParams} instead.
   */
  @Deprecated
  @JsonIgnore
  public String getLanguage() {
    throw new IllegalStateException(
        "DesignedVoice.getLanguage() is unavailable: the voice-design response has no language "
            + "field; use language_hints in VoiceDesignCreateParams");
  }

  /** Preview audio: {@code data} (base64), {@code sample_rate}, {@code response_format}. */
  public Map<String, Object> getPreviewAudio() {
    return previewAudio;
  }

  public String getTargetModel() {
    return targetModel;
  }

  public String getStatus() {
    return status;
  }

  public String getGmtCreate() {
    return gmtCreate;
  }

  public String getGmtModified() {
    return gmtModified;
  }

  public String getVoicePrompt() {
    return voicePrompt;
  }

  public String getPreviewText() {
    return previewText;
  }
}
