// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.transport.ws;

public final class WsSessionInfo {
  private final String connectionId;
  private final String sessionId;

  WsSessionInfo(String connectionId, String sessionId) {
    this.connectionId = connectionId;
    this.sessionId = sessionId;
  }

  public String getConnectionId() {
    return connectionId;
  }

  public String getSessionId() {
    return sessionId;
  }
}
