// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.audio;

/** Delegation mode of a Qwen Live session ({@code session.delegation.type}). */
public enum QwenLiveDelegationType {
  CLIENT("client"),
  RESPONSES("responses");

  private final String wireValue;

  QwenLiveDelegationType(String wireValue) {
    this.wireValue = wireValue;
  }

  public String getWireValue() {
    return wireValue;
  }
}
