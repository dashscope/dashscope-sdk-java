// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.happyoyster;

/**
 * Update-script request: travel id and a scriptList carrying exactly 45 acts are required (server
 * owns the cap); userAgent is optional telemetry.
 */
public final class UpdateScriptParams {
  private final String encryptedTravelId;
  private final ScriptList scriptList;
  private final String userAgent;

  private UpdateScriptParams(Builder b) {
    this.encryptedTravelId = b.encryptedTravelId;
    this.scriptList = b.scriptList;
    this.userAgent = b.userAgent;
  }

  public static Builder builder() {
    return new Builder();
  }

  public String getEncryptedTravelId() {
    return encryptedTravelId;
  }

  public ScriptList getScriptList() {
    return scriptList;
  }

  public String getUserAgent() {
    return userAgent;
  }

  public static final class Builder {
    private String encryptedTravelId;
    private ScriptList scriptList;
    private String userAgent;

    private Builder() {}

    public Builder encryptedTravelId(String encryptedTravelId) {
      this.encryptedTravelId = encryptedTravelId;
      return this;
    }

    public Builder scriptList(ScriptList scriptList) {
      this.scriptList = scriptList;
      return this;
    }

    public Builder userAgent(String userAgent) {
      this.userAgent = userAgent;
      return this;
    }

    public UpdateScriptParams build() {
      return new UpdateScriptParams(this);
    }
  }
}
