// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.resource;

import com.alibaba.dashscope.applications.agentstudio.exception.NoApiKeyException;
import com.alibaba.dashscope.errors.ApiConnectionException;
import com.alibaba.dashscope.errors.ApiTimeoutException;
import com.alibaba.dashscope.errors.DashScopeException;
import com.alibaba.dashscope.errors.Errors;
import com.alibaba.dashscope.errors.SdkErrorCode;
import com.alibaba.dashscope.errors.SdkException;
import java.io.IOException;
import java.net.SocketTimeoutException;

/**
 * Single boundary translating residual checked errors into the 3.0 errors family. HTTP-layer
 * failures are already raised by the shared transport; only SDK-side conditions (validation,
 * missing key, IO from the still-raw SSE path) arrive here.
 */
final class AgentStudioErrors {
  private AgentStudioErrors() {}

  static RuntimeException translate(Throwable e) {
    if (e instanceof DashScopeException || e instanceof IllegalArgumentException) {
      return (RuntimeException) e;
    }
    if (e instanceof NoApiKeyException) {
      return Errors.fromSdkErrorCode(SdkErrorCode.SDK_INVALID_API_KEY.getCode(), e.getMessage(), e);
    }
    if (e instanceof IOException) {
      return network(e);
    }
    return new SdkException(String.valueOf(e.getMessage()), e.getClass().getName(), null, false, e);
  }

  static RuntimeException network(Throwable e) {
    String detail = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    if (e instanceof SocketTimeoutException) {
      return new ApiTimeoutException(
          detail, SdkErrorCode.SDK_AGENTSTUDIO_API_TIMEOUT_ERROR.getCode(), e);
    }
    return new ApiConnectionException(
        detail, SdkErrorCode.SDK_AGENTSTUDIO_API_CONNECTION_ERROR.getCode(), e);
  }
}
