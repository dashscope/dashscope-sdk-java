// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.transport.ws;

/** A real physical termination after a successful WebSocket upgrade, never a pool return. */
public final class WsCloseInfo {
  private final WsConnectionInfo connectionInfo;
  private final Integer code;
  private final String reason;
  private final Throwable failure;
  private final boolean clean;

  WsCloseInfo(
      WsConnectionInfo connectionInfo,
      Integer code,
      String reason,
      Throwable failure,
      boolean clean) {
    this.connectionInfo = connectionInfo;
    this.code = code;
    this.reason = reason;
    this.failure = failure;
    this.clean = clean;
  }

  public WsConnectionInfo getConnectionInfo() {
    return connectionInfo;
  }
  /** Null when no actual peer close frame was observed. */
  public Integer getCode() {
    return code;
  }

  public String getReason() {
    return reason;
  }
  /** Mapped transport failure on abnormal termination; null for onClosed. */
  public Throwable getFailure() {
    return failure;
  }
  /** True only for actual onClosed, not merely a local close request or onClosing. */
  public boolean isClean() {
    return clean;
  }
}
