// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.audio;

import com.alibaba.dashscope.types.common.Usage;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Result of one HTTP TTS call (2.x {@code HttpSpeechSynthesisResult} parity). The service either
 * streams base64 audio, aggregated into {@link #getAudioData()}, or answers with a single JSON body
 * carrying a download URL ({@link #getUrl()} / {@link #getId()} / {@link #getExpiresAt()}).
 *
 * <p>{@code output} is not retained: its {@code finish_reason} and {@code audio} metadata are
 * copied into scalar fields so a large base64 frame is never held twice.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class TtsSynthesisResult {
  @JsonProperty("request_id")
  private String requestId;

  @JsonProperty("usage")
  private Usage usage;

  @JsonIgnore private byte[] audioData;

  // Filled only by readOutput; @JsonIgnore keeps same-named top-level wire fields from
  // silently overwriting the values copied out of the {@code output} object.
  @JsonIgnore private String finishReason;
  @JsonIgnore private String url;
  @JsonIgnore private String id;
  @JsonIgnore private Long expiresAt;

  @JsonProperty("output")
  void readOutput(JsonNode output) {
    if (output == null || !output.isObject()) {
      return;
    }
    JsonNode reason = output.get("finish_reason");
    if (reason != null && reason.isTextual()) {
      finishReason = reason.asText();
    }
    JsonNode audio = output.get("audio");
    if (audio != null && audio.isObject()) {
      JsonNode u = audio.get("url");
      if (u != null && u.isTextual()) {
        url = u.asText();
      }
      JsonNode audioId = audio.get("id");
      if (audioId != null && audioId.isTextual()) {
        id = audioId.asText();
      }
      JsonNode expires = audio.get("expires_at");
      if (expires != null && expires.isNumber()) {
        expiresAt = expires.asLong();
      }
    }
  }

  public String getRequestId() {
    return requestId;
  }

  /** Filled by the service from response headers when the body omits {@code request_id}. */
  public void setRequestId(String requestId) {
    this.requestId = requestId;
  }

  public Usage getUsage() {
    return usage;
  }

  public String getFinishReason() {
    return finishReason;
  }

  /** Audio bytes; non-null only for the streaming (SSE) form, otherwise see {@link #getUrl()}. */
  public byte[] getAudioData() {
    return audioData;
  }

  public void setAudioData(byte[] audioData) {
    this.audioData = audioData;
  }

  public boolean hasAudioData() {
    return audioData != null && audioData.length > 0;
  }

  public int getAudioDataSize() {
    return audioData == null ? 0 : audioData.length;
  }

  /** Download URL; non-null only for the JSON form. */
  public String getUrl() {
    return url;
  }

  public String getId() {
    return id;
  }

  public Long getExpiresAt() {
    return expiresAt;
  }

  public boolean hasAudioUrl() {
    return url != null && !url.isEmpty();
  }
}
