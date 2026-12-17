// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.happyoyster;

import java.util.List;

/**
 * Directing world creation: resolution plus prompt (simple) or scriptList (scriptlist) are
 * required; creationModel defaults to simple server-side when omitted.
 */
public final class DirectingWorldCreateParams {
  private final String resolution;
  private final String creationModel;
  private final String prompt;
  private final String eventStyle;
  private final String layout;
  private final String narrative;
  private final String refWorldId;
  private final ImageRef firstFrameImage;
  private final List<ImageRef> inputImages;
  private final ScriptList scriptList;

  private DirectingWorldCreateParams(Builder b) {
    this.resolution = b.resolution;
    this.creationModel = b.creationModel;
    this.prompt = b.prompt;
    this.eventStyle = b.eventStyle;
    this.layout = b.layout;
    this.narrative = b.narrative;
    this.refWorldId = b.refWorldId;
    this.firstFrameImage = b.firstFrameImage;
    this.inputImages = b.inputImages;
    this.scriptList = b.scriptList;
  }

  public static Builder builder() {
    return new Builder();
  }

  public String getResolution() {
    return resolution;
  }

  public String getCreationModel() {
    return creationModel;
  }

  public String getPrompt() {
    return prompt;
  }

  public String getEventStyle() {
    return eventStyle;
  }

  public String getLayout() {
    return layout;
  }

  public String getNarrative() {
    return narrative;
  }

  public String getRefWorldId() {
    return refWorldId;
  }

  public ImageRef getFirstFrameImage() {
    return firstFrameImage;
  }

  public List<ImageRef> getInputImages() {
    return inputImages;
  }

  public ScriptList getScriptList() {
    return scriptList;
  }

  public static final class Builder {
    private String resolution;
    private String creationModel;
    private String prompt;
    private String eventStyle;
    private String layout;
    private String narrative;
    private String refWorldId;
    private ImageRef firstFrameImage;
    private List<ImageRef> inputImages;
    private ScriptList scriptList;

    private Builder() {}

    public Builder resolution(String resolution) {
      this.resolution = resolution;
      return this;
    }

    public Builder creationModel(String creationModel) {
      this.creationModel = creationModel;
      return this;
    }

    public Builder prompt(String prompt) {
      this.prompt = prompt;
      return this;
    }

    public Builder eventStyle(String eventStyle) {
      this.eventStyle = eventStyle;
      return this;
    }

    public Builder layout(String layout) {
      this.layout = layout;
      return this;
    }

    public Builder narrative(String narrative) {
      this.narrative = narrative;
      return this;
    }

    public Builder refWorldId(String refWorldId) {
      this.refWorldId = refWorldId;
      return this;
    }

    public Builder firstFrameImage(ImageRef firstFrameImage) {
      this.firstFrameImage = firstFrameImage;
      return this;
    }

    public Builder inputImages(List<ImageRef> inputImages) {
      this.inputImages = inputImages;
      return this;
    }

    public Builder scriptList(ScriptList scriptList) {
      this.scriptList = scriptList;
      return this;
    }

    public DirectingWorldCreateParams build() {
      return new DirectingWorldCreateParams(this);
    }
  }
}
