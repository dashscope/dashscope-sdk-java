// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.happyoyster;

/** Adventure world creation: perspective, prompt and firstFrameImage are required. */
public final class AdventureWorldCreateParams {
  private final Boolean async;
  private final String perspective;
  private final String prompt;
  private final String creationModel;
  private final String uploadMode;
  private final String refWorldId;
  private final ImageRef firstFrameImage;

  private AdventureWorldCreateParams(Builder b) {
    this.async = b.async;
    this.perspective = b.perspective;
    this.prompt = b.prompt;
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

  public String getPerspective() {
    return perspective;
  }

  public String getPrompt() {
    return prompt;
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
    private String perspective;
    private String prompt;
    private String creationModel;
    private String uploadMode;
    private String refWorldId;
    private ImageRef firstFrameImage;

    private Builder() {}

    public Builder async(Boolean async) {
      this.async = async;
      return this;
    }

    public Builder perspective(String perspective) {
      this.perspective = perspective;
      return this;
    }

    public Builder prompt(String prompt) {
      this.prompt = prompt;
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

    public AdventureWorldCreateParams build() {
      return new AdventureWorldCreateParams(this);
    }
  }
}
