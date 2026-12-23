// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.transport.ws;

public final class WsTaskInfo {
  private final String connectionId;
  private final String taskId;
  private final String requestId;

  WsTaskInfo(String connectionId, TaskEvent event) {
    this.connectionId = connectionId;
    this.taskId = event.getTaskId();
    this.requestId = event.getRequestId() != null ? event.getRequestId() : taskId;
  }

  public String getConnectionId() {
    return connectionId;
  }

  public String getTaskId() {
    return taskId;
  }

  public String getRequestId() {
    return requestId;
  }
}
