// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.happyoyster;

/** Image reference: url and base64 are mutually exclusive; referenceType defaults to "default". */
public final class ImageRef {
  private String url;
  private String base64;
  private String referenceType;

  private ImageRef() {}

  private ImageRef(Builder b) {
    this.url = b.url;
    this.base64 = b.base64;
    this.referenceType = b.referenceType;
  }

  public static Builder builder() {
    return new Builder();
  }

  public String getUrl() {
    return url;
  }

  public String getBase64() {
    return base64;
  }

  public String getReferenceType() {
    return referenceType;
  }

  public static final class Builder {
    private String url;
    private String base64;
    private String referenceType;

    private Builder() {}

    public Builder url(String url) {
      this.url = url;
      return this;
    }

    public Builder base64(String base64) {
      this.base64 = base64;
      return this;
    }

    public Builder referenceType(String referenceType) {
      this.referenceType = referenceType;
      return this;
    }

    public ImageRef build() {
      return new ImageRef(this);
    }
  }
}
