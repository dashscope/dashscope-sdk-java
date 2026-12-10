// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.messages;

import com.fasterxml.jackson.annotation.JsonInclude;

/** Prompt-cache breakpoint marker: {@code type} is fixed to "ephemeral"; {@code ttl} 5m / 1h. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public final class CacheControl {
  private final String type = "ephemeral";
  private String ttl;

  private CacheControl(Builder b) {
    this.ttl = b.ttl;
  }

  public static Builder builder() {
    return new Builder();
  }

  public String getType() {
    return type;
  }

  public String getTtl() {
    return ttl;
  }

  public static final class Builder {
    private String ttl;

    public Builder ttl(String ttl) {
      this.ttl = ttl;
      return this;
    }

    public CacheControl build() {
      return new CacheControl(this);
    }
  }
}
