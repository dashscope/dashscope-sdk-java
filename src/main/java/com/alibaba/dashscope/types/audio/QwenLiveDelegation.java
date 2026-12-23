// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.audio;

import com.alibaba.dashscope.transport.JsonSupport;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Who produces replies for a Qwen Live session. {@code responses} delegation requires a backend
 * {@link QwenLiveResponsesConfig}; the other modes must not carry one.
 */
public final class QwenLiveDelegation {
  private final QwenLiveDelegationType type;
  private final QwenLiveResponsesConfig responses;

  private QwenLiveDelegation(Builder b) {
    this.type = b.type;
    this.responses = b.responses;
  }

  public static Builder builder() {
    return new Builder();
  }

  public QwenLiveDelegationType getType() {
    return type;
  }

  public QwenLiveResponsesConfig getResponses() {
    return responses;
  }

  ObjectNode toJson() {
    ObjectNode node = JsonSupport.mapper().createObjectNode();
    node.put("type", type.getWireValue());
    if (responses != null) {
      node.set("responses", responses.toJson());
    }
    return node;
  }

  public static final class Builder {
    private QwenLiveDelegationType type;
    private QwenLiveResponsesConfig responses;

    private Builder() {}

    public Builder type(QwenLiveDelegationType type) {
      this.type = type;
      return this;
    }

    public Builder responses(QwenLiveResponsesConfig responses) {
      this.responses = responses;
      return this;
    }

    public QwenLiveDelegation build() {
      if (type == null) {
        throw new IllegalArgumentException("delegation.type is required");
      }
      if (type == QwenLiveDelegationType.RESPONSES && responses == null) {
        throw new IllegalArgumentException("delegation.responses is required in responses mode");
      }
      if (type != QwenLiveDelegationType.RESPONSES && responses != null) {
        throw new IllegalArgumentException("only responses delegation may carry responses");
      }
      return new QwenLiveDelegation(this);
    }
  }
}
