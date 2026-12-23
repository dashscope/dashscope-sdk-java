// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.audio;

import java.util.List;
import java.util.Map;

/** Voice design parameters; preview settings belong to root {@code parameters}. */
public final class VoiceDesignCreateParams {
  private final String targetModel;
  private final String voicePrompt;
  private final String previewText;
  private final String prefix;
  private final List<String> languageHints;
  private final Map<String, Object> extraInput;
  private final String model;
  private final Map<String, Object> parameters;

  private VoiceDesignCreateParams(Builder b) {
    this.targetModel = b.targetModel;
    this.voicePrompt = b.voicePrompt;
    this.previewText = b.previewText;
    this.prefix = b.prefix;
    this.languageHints = b.languageHints;
    this.extraInput = b.extraInput;
    this.model = b.model;
    this.parameters = b.parameters;
  }

  public static Builder builder() {
    return new Builder();
  }

  public String getTargetModel() {
    return targetModel;
  }

  public String getVoicePrompt() {
    return voicePrompt;
  }

  public String getPreviewText() {
    return previewText;
  }

  public String getPrefix() {
    return prefix;
  }

  public List<String> getLanguageHints() {
    return languageHints;
  }

  public Map<String, Object> getExtraInput() {
    return extraInput;
  }

  public String getModel() {
    return model;
  }

  public Map<String, Object> getParameters() {
    return parameters;
  }

  public static final class Builder {
    private String targetModel;
    private String voicePrompt;
    private String previewText;
    private String prefix;
    private List<String> languageHints;
    private Map<String, Object> extraInput;
    private String model;
    private Map<String, Object> parameters;

    private Builder() {}

    public Builder targetModel(String targetModel) {
      this.targetModel = targetModel;
      return this;
    }

    public Builder voicePrompt(String voicePrompt) {
      this.voicePrompt = voicePrompt;
      return this;
    }

    public Builder previewText(String previewText) {
      this.previewText = previewText;
      return this;
    }

    /** Required prefix for the created voice ID; cannot be supplied only through extraInput. */
    public Builder prefix(String prefix) {
      this.prefix = prefix;
      return this;
    }

    /** Optional input language hint array, for example {@code ["zh"]}. */
    public Builder languageHints(List<String> languageHints) {
      this.languageHints = languageHints;
      return this;
    }

    public Builder extraInput(Map<String, Object> extraInput) {
      this.extraInput = extraInput;
      return this;
    }

    public Builder model(String model) {
      this.model = model;
      return this;
    }

    public Builder parameters(Map<String, Object> parameters) {
      this.parameters = parameters;
      return this;
    }

    public VoiceDesignCreateParams build() {
      if (targetModel == null || targetModel.isEmpty()) {
        throw new IllegalArgumentException("targetModel is required");
      }
      if (prefix == null || prefix.isEmpty()) {
        throw new IllegalArgumentException("prefix is required");
      }
      if (voicePrompt == null || voicePrompt.isEmpty()) {
        throw new IllegalArgumentException("voicePrompt is required");
      }
      if (previewText == null || previewText.isEmpty()) {
        throw new IllegalArgumentException("previewText is required");
      }
      return new VoiceDesignCreateParams(this);
    }
  }
}
