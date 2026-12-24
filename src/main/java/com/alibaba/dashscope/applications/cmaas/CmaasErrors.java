/*
 * Copyright (c) 2026 Alibaba Group and its affiliates
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.alibaba.dashscope.applications.cmaas;

import com.alibaba.dashscope.errors.ApiStatusException;

/** Factories and helpers for CMaaS {@link ApiStatusException} errors. */
public final class CmaasErrors {

  private CmaasErrors() {}

  public static ApiStatusException of(String message) {
    return new ApiStatusException(message, null, null, null, null, null);
  }

  public static ApiStatusException of(String message, Throwable cause) {
    return new ApiStatusException(message, null, null, null, null, null, cause);
  }

  public static ApiStatusException of(
      Integer statusCode, String code, String message, String requestId) {
    return new ApiStatusException(message, code, statusCode, requestId, null, null);
  }

  public static ApiStatusException of(
      Integer statusCode, String code, String message, String requestId, Throwable cause) {
    return new ApiStatusException(message, code, statusCode, requestId, null, null, cause);
  }

  /** Returns the plain-text message of {@code error}. */
  public static String message(Throwable error) {
    return error.getMessage();
  }

  /** Copies SDK error metadata with a new request id, retaining the original error as its cause. */
  public static RuntimeException withRequestId(Throwable error, String requestId) {
    if (requestId == null || requestId.isEmpty()) {
      return error instanceof RuntimeException
          ? (RuntimeException) error
          : of(error.getMessage(), error);
    }
    if (error instanceof ApiStatusException) {
      ApiStatusException ae = (ApiStatusException) error;
      return new ApiStatusException(
          ae.getMessage(),
          ae.getCode(),
          ae.getStatusCode(),
          requestId,
          ae.getBody(),
          ae.getHeaders(),
          error);
    }
    return of(error.getMessage(), error);
  }

  /** Extracts the gateway request id from an SDK exception chain. */
  public static String requestIdFrom(Throwable error) {
    Throwable current = error;
    while (current != null) {
      if (current instanceof ApiStatusException) {
        String requestId = ((ApiStatusException) current).getRequestId();
        if (requestId != null && !requestId.isEmpty()) {
          return requestId;
        }
      }
      current = current.getCause();
    }
    return "";
  }

  public static int statusFrom(Throwable error, int defaultStatus) {
    for (Throwable cause = error; cause != null; cause = cause.getCause()) {
      if (cause instanceof ApiStatusException) {
        Integer status = ((ApiStatusException) cause).getStatusCode();
        if (status != null && status >= 100 && status <= 599) {
          return status;
        }
      }
    }
    return defaultStatus;
  }

  static String codeFrom(Throwable error) {
    for (Throwable cause = error; cause != null; cause = cause.getCause()) {
      if (cause instanceof ApiStatusException) {
        String code = ((ApiStatusException) cause).getCode();
        if (code != null && !code.isEmpty()) {
          return code;
        }
      }
    }
    return null;
  }

  /** Whether the gateway reported a recoverable session-key failure (worth a re-negotiation). */
  static boolean isRecoverableSessionError(Throwable error) {
    if (!(error instanceof ApiStatusException)) {
      return false;
    }
    String code = ((ApiStatusException) error).getCode();
    return "SessionKeyUnavailable".equals(code) || "UnprocessableEntity".equals(code);
  }
}
