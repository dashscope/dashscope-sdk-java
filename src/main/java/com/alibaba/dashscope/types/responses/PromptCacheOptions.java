// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.responses;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Prompt-cache options: {@code mode} implicit (default) / explicit; {@code ttl} 5m (default) / 1h.
 * Values pass through without hard validation so new server modes/ttls keep working.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public final class PromptCacheOptions {
  private String mode;
  private String ttl;

  private PromptCacheOptions() {} // Jackson instantiator for gateway echoes on StoredResponse

  private PromptCacheOptions(Builder b) {
    this.mode = b.mode;
    this.ttl = b.ttl;
  }

  public static Builder builder() {
    return new Builder();
  }

  public String getMode() {
    return mode;
  }

  public String getTtl() {
    return ttl;
  }

  public static final class Builder {
    private String mode;
    private String ttl;

    public Builder mode(String mode) {
      this.mode = mode;
      return this;
    }

    public Builder ttl(String ttl) {
      this.ttl = ttl;
      return this;
    }

    public PromptCacheOptions build() {
      return new PromptCacheOptions(this);
    }
  }
}
