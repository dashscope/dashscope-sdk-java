// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.audio;

import com.alibaba.dashscope.transport.ws.WsConnectionInfo;
import com.alibaba.dashscope.types.audio.RealtimeEvent;

public interface RealtimeListener {
  void onEvent(RealtimeEvent event);

  default void onConnected(WsConnectionInfo info) {}

  default void onComplete() {}

  default void onError(Throwable error) {}
}
