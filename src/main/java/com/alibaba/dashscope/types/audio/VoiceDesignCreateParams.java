// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.audio;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Parameters for {@code audio().voiceDesign().create} (qwen voice design). Named fields win over
 * the {@link Builder#extraInput(Map)} escape hatch; {@code model} overrides the default
 * customization model ({@code voice-enrollment}).
 */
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

  /** Required voice-name prefix: 1-10 alphanumeric characters. */
  public String getPrefix() {
    return prefix;
  }

  /** Optional language hints; the server currently uses only the first element (zh/en). */
  public List<String> getLanguageHints() {
    return languageHints;
  }

  /**
   * @deprecated Use {@link #getPrefix()}.
   */
  @Deprecated
  public String getPreferredName() {
    return prefix;
  }

  /**
   * @deprecated Use {@link #getLanguageHints()}.
   */
  @Deprecated
  public String getLanguage() {
    return languageHints == null || languageHints.isEmpty() ? null : languageHints.get(0);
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
    private boolean legacyPreferredName;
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

    public Builder prefix(String prefix) {
      this.prefix = prefix;
      this.legacyPreferredName = false;
      return this;
    }

    /**
     * @deprecated Use {@link #prefix(String)}.
     */
    @Deprecated
    public Builder preferredName(String preferredName) {
      this.prefix = preferredName;
      this.legacyPreferredName = true;
      return this;
    }

    public Builder languageHints(List<String> languageHints) {
      this.languageHints = languageHints;
      return this;
    }

    /**
     * @deprecated Use {@link #languageHints(List)} with a single-element list.
     */
    @Deprecated
    public Builder language(String language) {
      this.languageHints = language == null ? null : Collections.singletonList(language);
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
      if (voicePrompt == null || voicePrompt.isEmpty()) {
        throw new IllegalArgumentException("voicePrompt is required");
      }
      if (previewText == null || previewText.isEmpty()) {
        throw new IllegalArgumentException("previewText is required");
      }
      if (prefix == null || prefix.isEmpty()) {
        if (legacyPreferredName) {
          throw new IllegalArgumentException(
              "preferredName is invalid; use prefix with 1-10 alphanumeric characters");
        }
        throw new IllegalArgumentException("prefix is required");
      }
      if (prefix.length() > 10 || !prefix.matches("[A-Za-z0-9]+")) {
        if (legacyPreferredName) {
          throw new IllegalArgumentException(
              "preferredName is invalid; use prefix with 1-10 alphanumeric characters");
        }
        throw new IllegalArgumentException("prefix must be 1-10 alphanumeric characters");
      }
      return new VoiceDesignCreateParams(this);
    }
  }
}
