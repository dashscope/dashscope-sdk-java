// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.happyoyster;

/**
 * Instruct request: travel id and content are required; clientRequestId is an optional idempotency
 * key and userAgent optional telemetry.
 */
public final class InstructParams {
  private final String encryptedTravelId;
  private final String content;
  private final String clientRequestId;
  private final String userAgent;

  private InstructParams(Builder b) {
    this.encryptedTravelId = b.encryptedTravelId;
    this.content = b.content;
    this.clientRequestId = b.clientRequestId;
    this.userAgent = b.userAgent;
  }

  public static Builder builder() {
    return new Builder();
  }

  public String getEncryptedTravelId() {
    return encryptedTravelId;
  }

  public String getContent() {
    return content;
  }

  public String getClientRequestId() {
    return clientRequestId;
  }

  public String getUserAgent() {
    return userAgent;
  }

  public static final class Builder {
    private String encryptedTravelId;
    private String content;
    private String clientRequestId;
    private String userAgent;

    private Builder() {}

    public Builder encryptedTravelId(String encryptedTravelId) {
      this.encryptedTravelId = encryptedTravelId;
      return this;
    }

    public Builder content(String content) {
      this.content = content;
      return this;
    }

    public Builder clientRequestId(String clientRequestId) {
      this.clientRequestId = clientRequestId;
      return this;
    }

    public Builder userAgent(String userAgent) {
      this.userAgent = userAgent;
      return this;
    }

    public InstructParams build() {
      return new InstructParams(this);
    }
  }
}
