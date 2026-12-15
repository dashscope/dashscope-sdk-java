// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.audio;

import java.util.List;
import java.util.Map;

/**
 * Parameters for {@code audio().generation().generate} (tts-next audio generation). Plain JSON
 * POST, not SSE: every knob lives inside {@code input}; audio is delivered by {@code
 * output.audio.url} (valid 24 hours), never by base64 {@code data}. There is no {@code voice} field
 * on this contract — reference audio is supplied via {@link Reference} items addressed as
 * {@code @voice1}/{@code @voice2}/{@code @voice3} inside {@code textPrompt}. Named fields win over
 * the {@link Builder#extraInput(Map)} escape hatch.
 */
public final class AudioGenerateParams {
  private final String model;
  private final String textPrompt;
  private final List<Reference> references;
  private final String format;
  private final Integer sampleRate;
  private final Integer channels;
  private final Integer volume;
  private final Boolean enableCbr;
  private final Integer bitRate;
  private final Integer quality;
  private final Double rate;
  private final Integer seed;
  private final Boolean enableAigcTag;
  private final Map<String, Object> extraInput;

  private AudioGenerateParams(Builder b) {
    this.model = b.model;
    this.textPrompt = b.textPrompt;
    this.references = b.references;
    this.format = b.format;
    this.sampleRate = b.sampleRate;
    this.channels = b.channels;
    this.volume = b.volume;
    this.enableCbr = b.enableCbr;
    this.bitRate = b.bitRate;
    this.quality = b.quality;
    this.rate = b.rate;
    this.seed = b.seed;
    this.enableAigcTag = b.enableAigcTag;
    this.extraInput = b.extraInput;
  }

  public static Builder builder() {
    return new Builder();
  }

  public String getModel() {
    return model;
  }

  public String getTextPrompt() {
    return textPrompt;
  }

  public List<Reference> getReferences() {
    return references;
  }

  public String getFormat() {
    return format;
  }

  public Integer getSampleRate() {
    return sampleRate;
  }

  public Integer getChannels() {
    return channels;
  }

  public Integer getVolume() {
    return volume;
  }

  public Boolean getEnableCbr() {
    return enableCbr;
  }

  public Integer getBitRate() {
    return bitRate;
  }

  public Integer getQuality() {
    return quality;
  }

  public Double getRate() {
    return rate;
  }

  public Integer getSeed() {
    return seed;
  }

  public Boolean getEnableAigcTag() {
    return enableAigcTag;
  }

  /** Extra input fields merged into {@code input}; named fields win on conflict. */
  public Map<String, Object> getExtraInput() {
    return extraInput;
  }

  /** One reference audio clip: public URL or base64 data URI, exactly one of the two. */
  public static final class Reference {
    private final String audioUrl;
    private final String audioData;

    private Reference(String audioUrl, String audioData) {
      this.audioUrl = audioUrl;
      this.audioData = audioData;
    }

    public static Reference ofUrl(String audioUrl) {
      return new Reference(audioUrl, null);
    }

    public static Reference ofData(String audioData) {
      return new Reference(null, audioData);
    }

    public String getAudioUrl() {
      return audioUrl;
    }

    public String getAudioData() {
      return audioData;
    }
  }

  public static final class Builder {
    private String model;
    private String textPrompt;
    private List<Reference> references;
    private String format;
    private Integer sampleRate;
    private Integer channels;
    private Integer volume;
    private Boolean enableCbr;
    private Integer bitRate;
    private Integer quality;
    private Double rate;
    private Integer seed;
    private Boolean enableAigcTag;
    private Map<String, Object> extraInput;

    private Builder() {}

    public Builder model(String model) {
      this.model = model;
      return this;
    }

    public Builder textPrompt(String textPrompt) {
      this.textPrompt = textPrompt;
      return this;
    }

    public Builder references(List<Reference> references) {
      this.references = references;
      return this;
    }

    /** Output container: {@code wav} (default), {@code mp3} or {@code pcm}. */
    public Builder format(String format) {
      this.format = format;
      return this;
    }

    public Builder sampleRate(Integer sampleRate) {
      this.sampleRate = sampleRate;
      return this;
    }

    /** 1 (mono) or 2 (stereo, the wire default). */
    public Builder channels(Integer channels) {
      this.channels = channels;
      return this;
    }

    public Builder volume(Integer volume) {
      this.volume = volume;
      return this;
    }

    /** Constant bitrate, MP3 only. */
    public Builder enableCbr(Boolean enableCbr) {
      this.enableCbr = enableCbr;
      return this;
    }

    /** kbps, MP3 CBR only. */
    public Builder bitRate(Integer bitRate) {
      this.bitRate = bitRate;
      return this;
    }

    /** VBR quality 0-9, MP3 only. */
    public Builder quality(Integer quality) {
      this.quality = quality;
      return this;
    }

    public Builder rate(Double rate) {
      this.rate = rate;
      return this;
    }

    public Builder seed(Integer seed) {
      this.seed = seed;
      return this;
    }

    public Builder enableAigcTag(Boolean enableAigcTag) {
      this.enableAigcTag = enableAigcTag;
      return this;
    }

    public Builder extraInput(Map<String, Object> extraInput) {
      this.extraInput = extraInput;
      return this;
    }

    public AudioGenerateParams build() {
      if (model == null || model.isEmpty()) {
        throw new IllegalArgumentException("model is required");
      }
      if (textPrompt == null || textPrompt.isEmpty()) {
        throw new IllegalArgumentException("textPrompt is required");
      }
      if (references != null) {
        for (Reference reference : references) {
          if (reference == null
              || (reference.getAudioUrl() == null) == (reference.getAudioData() == null)) {
            throw new IllegalArgumentException(
                "each reference requires exactly one of audioUrl/audioData");
          }
        }
      }
      if (channels != null && channels != 1 && channels != 2) {
        throw new IllegalArgumentException("channels must be 1 or 2");
      }
      return new AudioGenerateParams(this);
    }
  }
}
