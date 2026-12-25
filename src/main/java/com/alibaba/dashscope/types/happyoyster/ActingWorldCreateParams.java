// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.happyoyster;

/**
 * Acting world creation: prompt and firstFrameImage are required; resolution defaults to 480p and
 * aspectRatio to 9:16 server-side.
 */
public final class ActingWorldCreateParams {
  private final Boolean async;
  private final String prompt;
  private final String resolution;
  private final String aspectRatio;
  private final String creationModel;
  private final String uploadMode;
  private final String refWorldId;
  private final ImageRef firstFrameImage;

  private ActingWorldCreateParams(Builder b) {
    this.async = b.async;
    this.prompt = b.prompt;
    this.resolution = b.resolution;
    this.aspectRatio = b.aspectRatio;
    this.creationModel = b.creationModel;
    this.uploadMode = b.uploadMode;
    this.refWorldId = b.refWorldId;
    this.firstFrameImage = b.firstFrameImage;
  }

  public static Builder builder() {
    return new Builder();
  }

  public Boolean getAsync() {
    return async;
  }

  public String getPrompt() {
    return prompt;
  }

  public String getResolution() {
    return resolution;
  }

  public String getAspectRatio() {
    return aspectRatio;
  }

  public String getCreationModel() {
    return creationModel;
  }

  public String getUploadMode() {
    return uploadMode;
  }

  public String getRefWorldId() {
    return refWorldId;
  }

  public ImageRef getFirstFrameImage() {
    return firstFrameImage;
  }

  public static final class Builder {
    private Boolean async;
    private String prompt;
    private String resolution;
    private String aspectRatio;
    private String creationModel;
    private String uploadMode;
    private String refWorldId;
    private ImageRef firstFrameImage;

    private Builder() {}

    public Builder async(Boolean async) {
      this.async = async;
      return this;
    }

    public Builder prompt(String prompt) {
      this.prompt = prompt;
      return this;
    }

    public Builder resolution(String resolution) {
      this.resolution = resolution;
      return this;
    }

    public Builder aspectRatio(String aspectRatio) {
      this.aspectRatio = aspectRatio;
      return this;
    }

    public Builder creationModel(String creationModel) {
      this.creationModel = creationModel;
      return this;
    }

    public Builder uploadMode(String uploadMode) {
      this.uploadMode = uploadMode;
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

    public ActingWorldCreateParams build() {
      return new ActingWorldCreateParams(this);
    }
  }
}
