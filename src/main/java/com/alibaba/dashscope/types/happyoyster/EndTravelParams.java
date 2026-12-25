// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.happyoyster;

/** POST /travels/end options; failCode marks an abnormal client-side termination. */
public final class EndTravelParams {
  private final String encryptedTravelId;
  private final String failCode;
  private final String userAgent;

  private EndTravelParams(Builder b) {
    this.encryptedTravelId = b.encryptedTravelId;
    this.failCode = b.failCode;
    this.userAgent = b.userAgent;
  }

  public static Builder builder() {
    return new Builder();
  }

  public String getEncryptedTravelId() {
    return encryptedTravelId;
  }

  public String getFailCode() {
    return failCode;
  }

  public String getUserAgent() {
    return userAgent;
  }

  public static final class Builder {
    private String encryptedTravelId;
    private String failCode;
    private String userAgent;

    private Builder() {}

    public Builder encryptedTravelId(String encryptedTravelId) {
      this.encryptedTravelId = encryptedTravelId;
      return this;
    }

    public Builder failCode(String failCode) {
      this.failCode = failCode;
      return this;
    }

    public Builder userAgent(String userAgent) {
      this.userAgent = userAgent;
      return this;
    }

    public EndTravelParams build() {
      return new EndTravelParams(this);
    }
  }
}
