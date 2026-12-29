// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.happyoyster;

import com.alibaba.dashscope.types.common.ResponseBase;

/** enter-travel result: Travel identity plus RTC join configuration for client SDKs. */
public final class EnterTravelResult extends ResponseBase {
  private String encryptedTravelId;
  private String encryptedWorldId;
  private Integer mode;
  private String creationModel;
  private String playUrl;
  private String firstFrame;
  private RtcConfig rtcConfig;
  private String version;
  private String aspectRatio;
  private Integer noStreamAutoEndTimeoutSec;
  private Integer maxExperienceTimeSec;

  public String getEncryptedTravelId() {
    return encryptedTravelId;
  }

  public String getEncryptedWorldId() {
    return encryptedWorldId;
  }

  public Integer getMode() {
    return mode;
  }

  public String getCreationModel() {
    return creationModel;
  }

  public String getPlayUrl() {
    return playUrl;
  }

  public String getFirstFrame() {
    return firstFrame;
  }

  public RtcConfig getRtcConfig() {
    return rtcConfig;
  }

  public String getVersion() {
    return version;
  }

  public String getAspectRatio() {
    return aspectRatio;
  }

  public Integer getNoStreamAutoEndTimeoutSec() {
    return noStreamAutoEndTimeoutSec;
  }

  public Integer getMaxExperienceTimeSec() {
    return maxExperienceTimeSec;
  }

  /** RTC room credentials consumed by the Android/iOS/Web client SDKs. */
  public static final class RtcConfig {
    private String channelId;
    private String appId;
    private String token;
    private String userId;

    public String getChannelId() {
      return channelId;
    }

    public String getAppId() {
      return appId;
    }

    public String getToken() {
      return token;
    }

    public String getUserId() {
      return userId;
    }
  }
}
