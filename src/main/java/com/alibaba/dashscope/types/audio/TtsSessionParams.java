// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.audio;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Parameters for {@code audio.tts().createSession} (ws duplex, task protocol). Known fields land in
 * {@code payload.parameters} of the run-task frame.
 */
public final class TtsSessionParams {
  private final String model;
  private final String voice;
  private final String format;
  private final Integer sampleRate;
  private final Integer volume;
  private final Float speechRate;
  private final Float pitchRate;
  private final Boolean enableSsml;
  private final String instruction;
  private final Integer seed;
  private final Integer style;
  private final List<String> languageHints;
  private final String preTaskId;
  private final Map<String, Object> parameters;

  private TtsSessionParams(Builder b) {
    this.model = b.model;
    this.voice = b.voice;
    this.format = b.format;
    this.sampleRate = b.sampleRate;
    this.volume = b.volume;
    this.speechRate = b.speechRate;
    this.pitchRate = b.pitchRate;
    this.enableSsml = b.enableSsml;
    this.instruction = b.instruction;
    this.seed = b.seed;
    this.style = b.style;
    this.languageHints = b.languageHints == null ? null : new ArrayList<>(b.languageHints);
    this.preTaskId = b.preTaskId;
    this.parameters = b.parameters;
  }

  public static Builder builder() {
    return new Builder();
  }

  public String getModel() {
    return model;
  }

  public String getVoice() {
    return voice;
  }

  public String getFormat() {
    return format;
  }

  public Integer getSampleRate() {
    return sampleRate;
  }

  public Integer getVolume() {
    return volume;
  }

  public Float getSpeechRate() {
    return speechRate;
  }

  public Float getPitchRate() {
    return pitchRate;
  }

  public Boolean getEnableSsml() {
    return enableSsml;
  }

  /** CosyVoice V3+ style instruction, carried as {@code instruction}. */
  public String getInstruction() {
    return instruction;
  }

  public Integer getSeed() {
    return seed;
  }

  public Integer getStyle() {
    return style;
  }

  public List<String> getLanguageHints() {
    return languageHints;
  }

  public String getPreTaskId() {
    return preTaskId;
  }

  public Map<String, Object> getParameters() {
    return parameters;
  }

  public static final class Builder {
    private String model;
    private String voice;
    private String format;
    private Integer sampleRate;
    private Integer volume;
    private Float speechRate;
    private Float pitchRate;
    private Boolean enableSsml;
    private String instruction;
    private Integer seed;
    private Integer style;
    private List<String> languageHints;
    private String preTaskId;
    private Map<String, Object> parameters;

    private Builder() {}

    public Builder model(String model) {
      this.model = model;
      return this;
    }

    public Builder voice(String voice) {
      this.voice = voice;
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

    public Builder volume(Integer volume) {
      this.volume = volume;
      return this;
    }

    public Builder speechRate(Float speechRate) {
      this.speechRate = speechRate;
      return this;
    }

    public Builder pitchRate(Float pitchRate) {
      this.pitchRate = pitchRate;
      return this;
    }

    public Builder enableSsml(Boolean enableSsml) {
      this.enableSsml = enableSsml;
      return this;
    }

    public Builder instruction(String instruction) {
      this.instruction = instruction;
      return this;
    }

    public Builder seed(Integer seed) {
      this.seed = seed;
      return this;
    }

    public Builder style(Integer style) {
      this.style = style;
      return this;
    }

    public Builder languageHints(List<String> languageHints) {
      this.languageHints = languageHints;
      return this;
    }

    public Builder preTaskId(String preTaskId) {
      this.preTaskId = preTaskId;
      return this;
    }

    public Builder parameters(Map<String, Object> parameters) {
      this.parameters = parameters;
      return this;
    }

    public TtsSessionParams build() {
      if (model == null || model.isEmpty()) {
        throw new IllegalArgumentException("model is required");
      }
      return new TtsSessionParams(this);
    }
  }
}
