// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.audio;

import com.alibaba.dashscope.transport.ws.WsConnectionInfo;
import com.fasterxml.jackson.databind.JsonNode;

public interface SynthesisListener {
  void onAudio(byte[] audio);

  default void onEvent(JsonNode event) {}

  default void onConnected(WsConnectionInfo info) {}

  default void onComplete() {}

  default void onError(Throwable error) {}
}
