// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.happyoyster;

import com.alibaba.dashscope.types.common.ResponseBase;
import java.util.List;

/** Travel lifecycle/stream status; failed entries carry errorCode/errorMessage as data fields. */
public final class TravelStatus extends ResponseBase {
  private String encryptedTravelId;
  private String status;
  private String rtcStatus;
  private String updateTime;
  private List<UserInstruction> userInstructions;
  private List<Chapter> chapters;
  private List<String> characterActions;
  private List<String> environmentActions;
  private String errorCode;
  private String errorMessage;

  public String getEncryptedTravelId() {
    return encryptedTravelId;
  }

  public String getStatus() {
    return status;
  }

  public String getRtcStatus() {
    return rtcStatus;
  }

  public String getUpdateTime() {
    return updateTime;
  }

  public List<UserInstruction> getUserInstructions() {
    return userInstructions;
  }

  public List<Chapter> getChapters() {
    return chapters;
  }

  public List<String> getCharacterActions() {
    return characterActions;
  }

  public List<String> getEnvironmentActions() {
    return environmentActions;
  }

  public String getErrorCode() {
    return errorCode;
  }

  public String getErrorMessage() {
    return errorMessage;
  }

  /** One applied user instruction with its execution window. */
  public static final class UserInstruction {
    private String instruction;
    private Long relativeStartTimeMs;
    private Long relativeEndTimeMs;
    private Double startTime;
    private Double endTime;
    private String status;

    public String getInstruction() {
      return instruction;
    }

    public Long getRelativeStartTimeMs() {
      return relativeStartTimeMs;
    }

    public Long getRelativeEndTimeMs() {
      return relativeEndTimeMs;
    }

    public Double getStartTime() {
      return startTime;
    }

    public Double getEndTime() {
      return endTime;
    }

    public String getStatus() {
      return status;
    }
  }

  /** One narrative chapter of the travel timeline. */
  public static final class Chapter {
    private Integer chapterId;
    private String title;
    private String brief;
    private List<Integer> actRange;
    private Double startTime;
    private Double endTime;
    private String chapterImage;

    public Integer getChapterId() {
      return chapterId;
    }

    public String getTitle() {
      return title;
    }

    public String getBrief() {
      return brief;
    }

    public List<Integer> getActRange() {
      return actRange;
    }

    public Double getStartTime() {
      return startTime;
    }

    public Double getEndTime() {
      return endTime;
    }

    public String getChapterImage() {
      return chapterImage;
    }
  }
}
