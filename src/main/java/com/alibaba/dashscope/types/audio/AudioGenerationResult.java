// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.audio;

import com.alibaba.dashscope.types.common.ResponseBase;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Result of {@code audio().generation().generate}: audio is delivered by {@link Audio#getUrl()}
 * (valid 24 hours; fetch it yourself, the SDK does not download it). {@link Audio#getData()} is
 * always empty on this contract.
 */
public final class AudioGenerationResult extends ResponseBase {
  @JsonProperty("finish_reason")
  private String finishReason;

  @JsonProperty("audio")
  private Audio audio;

  @JsonProperty("usage")
  private Usage usage;

  public String getFinishReason() {
    return finishReason;
  }

  public Audio getAudio() {
    return audio;
  }

  public Usage getUsage() {
    return usage;
  }

  /** The generated audio descriptor; {@code url} is the delivery channel (24h validity). */
  public static final class Audio {
    @JsonProperty("data")
    private String data;

    @JsonProperty("url")
    private String url;

    @JsonProperty("id")
    private String id;

    @JsonProperty("expires_at")
    private Long expiresAt;

    @JsonProperty("duration")
    private Double duration;

    /** Always empty on this contract; audio arrives via {@link #getUrl()}. */
    public String getData() {
      return data;
    }

    public String getUrl() {
      return url;
    }

    public String getId() {
      return id;
    }

    public Long getExpiresAt() {
      return expiresAt;
    }

    /** Generated audio length in seconds (fractional). */
    public Double getDuration() {
      return duration;
    }
  }

  /** Billing usage: generated audio duration in whole seconds. */
  public static final class Usage {
    @JsonProperty("duration")
    private Integer duration;

    public Integer getDuration() {
      return duration;
    }
  }
}
