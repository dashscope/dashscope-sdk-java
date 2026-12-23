// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.audio;

import com.alibaba.dashscope.transport.JsonSupport;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Map;

/**
 * Turn detection of a Qwen Live session ({@code session.turn_detection}). Duplex conversation uses
 * {@code type("duplex")} with the {@code qwen-audio-4.0-realtime-preview} session model; omitting
 * turn detection on {@code session.update} clears the deployment default.
 */
public final class QwenLiveTurnDetection {
  private final String type;
  private final Map<String, Object> parameters;

  private QwenLiveTurnDetection(Builder b) {
    this.type = b.type;
    this.parameters = b.parameters;
  }

  public static Builder builder() {
    return new Builder();
  }

  public String getType() {
    return type;
  }

  public Map<String, Object> getParameters() {
    return parameters;
  }

  ObjectNode toJson() {
    ObjectNode node = JsonSupport.mapper().createObjectNode();
    QwenLiveJson.merge(node, parameters, "type");
    node.put("type", type);
    return node;
  }

  public static final class Builder {
    private String type;
    private Map<String, Object> parameters;

    private Builder() {}

    public Builder type(String type) {
      this.type = type;
      return this;
    }

    public Builder parameters(Map<String, Object> parameters) {
      this.parameters = parameters;
      return this;
    }

    public QwenLiveTurnDetection build() {
      QwenLiveJson.requireText(type, "turn_detection.type");
      return new QwenLiveTurnDetection(this);
    }
  }
}
