// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.happyoyster;

import com.alibaba.dashscope.types.common.ResponseBase;

/** Recorded video plus composed variants; Directing recommends withInstructionAndWatermark. */
public final class TravelArtifacts extends ResponseBase {
  private String encryptedTravelId;
  private String composeStatus;
  private Video video;

  public String getEncryptedTravelId() {
    return encryptedTravelId;
  }

  public String getComposeStatus() {
    return composeStatus;
  }

  public Video getVideo() {
    return video;
  }

  /** The four composition variants of the recorded travel video. */
  public static final class Video {
    private VideoArtifact original;
    private VideoArtifact withWatermark;
    private VideoArtifact withInstruction;
    private VideoArtifact withInstructionAndWatermark;

    public VideoArtifact getOriginal() {
      return original;
    }

    public VideoArtifact getWithWatermark() {
      return withWatermark;
    }

    public VideoArtifact getWithInstruction() {
      return withInstruction;
    }

    public VideoArtifact getWithInstructionAndWatermark() {
      return withInstructionAndWatermark;
    }
  }

  /** One video variant; url appears once composition completes. */
  public static final class VideoArtifact {
    private String url;
    private String status;
    private String resolution;
    private Integer durationSec;

    public String getUrl() {
      return url;
    }

    public String getStatus() {
      return status;
    }

    public String getResolution() {
      return resolution;
    }

    public Integer getDurationSec() {
      return durationSec;
    }
  }
}
