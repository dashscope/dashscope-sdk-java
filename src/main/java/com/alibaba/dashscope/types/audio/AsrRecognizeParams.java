// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.audio;

import java.util.Map;

/**
 * Complete-audio recognition over HTTP SSE for Qwen-Audio-ASR. {@code audio} accepts an HTTPS URL
 * or a local path uploaded by the SDK; {@code oss://} references are only valid when returned by an
 * SDK upload (reuse across requests). {@link Builder#parameters(Map)} and {@link
 * Builder#asrOptions(Map)} pass values through unchanged; supported options depend on the selected
 * model's protocol, not on the SDK exposing a passthrough field.
 */
public final class AsrRecognizeParams {
  public static final String DEFAULT_MODEL = "qwen-audio-3.1-asr-flash";

  private final String model;
  private final String audio;
  private final String format;
  private final Integer sampleRate;
  private final Map<String, Object> asrOptions;
  private final Map<String, Object> parameters;
  private final Map<String, Object> extraInput;

  private AsrRecognizeParams(Builder b) {
    this.model = b.model;
    this.audio = b.audio;
    this.format = b.format;
    this.sampleRate = b.sampleRate;
    this.asrOptions = b.asrOptions;
    this.parameters = b.parameters;
    this.extraInput = b.extraInput;
  }

  public static Builder builder() {
    return new Builder();
  }

  public String getModel() {
    return model;
  }

  public String getAudio() {
    return audio;
  }

  public String getFormat() {
    return format;
  }

  public Integer getSampleRate() {
    return sampleRate;
  }

  /** Written as {@code parameters.asr_options}. */
  public Map<String, Object> getAsrOptions() {
    return asrOptions;
  }

  /** Passthrough into the wire {@code parameters} object, merged last. */
  public Map<String, Object> getParameters() {
    return parameters;
  }

  /** Passthrough into the wire {@code input} object. */
  public Map<String, Object> getExtraInput() {
    return extraInput;
  }

  public static final class Builder {
    private String model = DEFAULT_MODEL;
    private String audio;
    private String format;
    private Integer sampleRate;
    private Map<String, Object> asrOptions;
    private Map<String, Object> parameters;
    private Map<String, Object> extraInput;

    private Builder() {}

    public Builder model(String model) {
      this.model = model == null || model.isEmpty() ? DEFAULT_MODEL : model;
      return this;
    }

    /** HTTPS URL or local file path; {@code oss://} only for references from an SDK upload. */
    public Builder audio(String audio) {
      this.audio = audio;
      return this;
    }

    public Builder format(String format) {
      this.format = format;
      return this;
    }

    public Builder sampleRate(Integer sampleRate) {
      this.sampleRate = sampleRate;
      return this;
    }

    public Builder asrOptions(Map<String, Object> asrOptions) {
      this.asrOptions = asrOptions;
      return this;
    }

    public Builder parameters(Map<String, Object> parameters) {
      this.parameters = parameters;
      return this;
    }

    public Builder extraInput(Map<String, Object> extraInput) {
      this.extraInput = extraInput;
      return this;
    }

    public AsrRecognizeParams build() {
      if (audio == null || audio.trim().isEmpty()) {
        throw new IllegalArgumentException("audio is required");
      }
      return new AsrRecognizeParams(this);
    }
  }
}
