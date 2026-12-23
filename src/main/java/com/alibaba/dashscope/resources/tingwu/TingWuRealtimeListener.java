// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.tingwu;

import com.alibaba.dashscope.transport.ws.WsConnectionInfo;
import com.fasterxml.jackson.databind.JsonNode;

/** Serial callbacks for a TingWu realtime session, delivered off the WebSocket I/O threads. */
@FunctionalInterface
public interface TingWuRealtimeListener {
  void onEvent(JsonNode event);

  default void onConnected(WsConnectionInfo info) {}

  default void onComplete() {}

  default void onError(Throwable error) {}
}
