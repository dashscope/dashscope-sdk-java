// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.happyoyster;

import com.alibaba.dashscope.types.common.ResponseBase;

/** One entry of GET /worlds; lighter than WorldDetail. */
public final class WorldSummary extends ResponseBase {
  private String encryptedWorldId;
  private String name;
  private String status;
  private Integer mode;
  private String previewUrl;
  private String perspective;
  private String creationModel;
  private String uploadMode;
  private String createdAt;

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

  public String getPreviewUrl() {
    return previewUrl;
  }

  public String getPerspective() {
    return perspective;
  }

  public String getCreationModel() {
    return creationModel;
  }

  public String getUploadMode() {
    return uploadMode;
  }

  public String getCreatedAt() {
    return createdAt;
  }
}
