// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.transport.ws;

import com.alibaba.dashscope.transport.JsonSupport;
import java.time.Duration;
import java.util.UUID;
import okhttp3.HttpUrl;
import okhttp3.Response;

public final class WsConnectionInfo {
  private final String connectionId;
  private final String url;
  private final int statusCode;
  private final String requestId;
  private final Duration handshakeDuration;

  WsConnectionInfo(Response response, Duration handshakeDuration) {
    this.connectionId = UUID.randomUUID().toString();
    HttpUrl endpoint =
        response
            .request()
            .url()
            .newBuilder()
            .username("")
            .password("")
            .query(null)
            .fragment(null)
            .build();
    this.url =
        (endpoint.isHttps() ? "wss" : "ws")
            + endpoint.toString().substring(endpoint.scheme().length());
    this.statusCode = response.code();
    this.requestId = JsonSupport.findRequestId(response.headers().toMultimap());
    this.handshakeDuration = handshakeDuration;
  }

  public String getConnectionId() {
    return connectionId;
  }

  /** Endpoint without user information, query parameters or fragment. */
  public String getUrl() {
    return url;
  }

  public int getStatusCode() {
    return statusCode;
  }

  /** Request ID from the upgrade response, not a task's request ID. */
  public String getRequestId() {
    return requestId;
  }

  public Duration getHandshakeDuration() {
    return handshakeDuration;
  }
}
