// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.transport;

import java.util.Map;

/**
 * Raw-byte GET result for non-JSON payloads (batch output/error file downloads). Success bodies are
 * returned verbatim; only error responses (status &ge; 400) are parsed for the error envelope.
 */
public final class RawResponse {
  private final int statusCode;
  private final Map<String, String> headers;
  private final byte[] body;
  private final String errorCode;
  private final String errorMessage;
  private final String requestId;

  public RawResponse(
      int statusCode,
      Map<String, String> headers,
      byte[] body,
      String errorCode,
      String errorMessage,
      String requestId) {
    this.statusCode = statusCode;
    this.headers = headers;
    this.body = body;
    this.errorCode = errorCode;
    this.errorMessage = errorMessage;
    this.requestId = requestId;
  }

  public int getStatusCode() {
    return statusCode;
  }

  public Map<String, String> getHeaders() {
    return headers;
  }

  public byte[] getBody() {
    return body;
  }

  public String getErrorCode() {
    return errorCode;
  }

  public String getErrorMessage() {
    return errorMessage;
  }

  public String getRequestId() {
    return requestId;
  }
}
