// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.happyoyster;

/** Rewind request: travel id and target second are required; userAgent is optional telemetry. */
public final class RewindParams {
  private final String encryptedTravelId;
  private final Double rewindToSec;
  private final String userAgent;

  private RewindParams(Builder b) {
    this.encryptedTravelId = b.encryptedTravelId;
    this.rewindToSec = b.rewindToSec;
    this.userAgent = b.userAgent;
  }

  public static Builder builder() {
    return new Builder();
  }

  public String getEncryptedTravelId() {
    return encryptedTravelId;
  }

  public Double getRewindToSec() {
    return rewindToSec;
  }

  public String getUserAgent() {
    return userAgent;
  }

  public static final class Builder {
    private String encryptedTravelId;
    private Double rewindToSec;
    private String userAgent;

    private Builder() {}

    public Builder encryptedTravelId(String encryptedTravelId) {
      this.encryptedTravelId = encryptedTravelId;
      return this;
    }

    public Builder rewindToSec(Double rewindToSec) {
      this.rewindToSec = rewindToSec;
      return this;
    }

    public Builder userAgent(String userAgent) {
      this.userAgent = userAgent;
      return this;
    }

    public RewindParams build() {
      return new RewindParams(this);
    }
  }
}
