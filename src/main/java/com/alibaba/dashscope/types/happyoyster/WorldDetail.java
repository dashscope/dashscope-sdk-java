// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.happyoyster;

import com.alibaba.dashscope.types.common.ResponseBase;
import java.util.List;

/** Full world metadata echoed by GET /worlds/detail; Directing adds scriptList. */
public final class WorldDetail extends ResponseBase {
  private String encryptedWorldId;
  private String name;
  private String status;
  private Integer mode;
  private String creationModel;
  private String prompt;
  private String eventStyle;
  private String perspective;
  private String uploadMode;
  private String resolution;
  private String aspectRatio;
  private String layout;
  private String narrative;
  private String refWorldId;
  private ImageRef firstFrameImage;
  private List<ImageRef> inputImages;
  private ImageRef sceneImage;
  private ImageRef roleImage;
  private String scenePrompt;
  private String rolePrompt;
  private ScriptList scriptList;
  private String previewUrl;
  private String createdAt;
  private String updatedAt;

  public String getEncryptedWorldId() {
    return encryptedWorldId;
  }

  public String getName() {
    return name;
  }

  public String getStatus() {
    return status;
  }

  public Integer getMode() {
    return mode;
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

  public String getPerspective() {
    return perspective;
  }

  public String getUploadMode() {
    return uploadMode;
  }

  public String getResolution() {
    return resolution;
  }

  public String getAspectRatio() {
    return aspectRatio;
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

  public ImageRef getSceneImage() {
    return sceneImage;
  }

  public ImageRef getRoleImage() {
    return roleImage;
  }

  public String getScenePrompt() {
    return scenePrompt;
  }

  public String getRolePrompt() {
    return rolePrompt;
  }

  public ScriptList getScriptList() {
    return scriptList;
  }

  public String getPreviewUrl() {
    return previewUrl;
  }

  public String getCreatedAt() {
    return createdAt;
  }

  public String getUpdatedAt() {
    return updatedAt;
  }
}
