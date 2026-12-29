// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.happyoyster;

import com.alibaba.dashscope.config.ResolvedConfig;
import com.alibaba.dashscope.errors.Errors;
import com.alibaba.dashscope.errors.PublicErrorCode;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import com.alibaba.dashscope.types.common.ResponseBase;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * HappyOyster endpoint derivation and numeric-envelope handling. Business responses (success and
 * business errors) arrive as HTTP 200 with {code, message, data}; gateway auth failures stay raw
 * 4xx/5xx and ride the transport error path.
 */
public final class HappyOysterSupport {
  private static final String NATIVE_SUFFIX = "/api/v1";
  private static final String MAAS_HOST_MARKER = ".maas.aliyuncs.com";

  private HappyOysterSupport() {}

  /** Absolute endpoint URL; mode is adventure, directing or acting; path starts with "/". */
  public static String endpoint(ResolvedConfig config, String mode, String path) {
    String base = config.getBaseUrl();
    String root;
    if (base.endsWith(NATIVE_SUFFIX)) {
      root = base.substring(0, base.length() - NATIVE_SUFFIX.length());
      if (!root.contains(MAAS_HOST_MARKER)) {
        throw new IllegalArgumentException(
            "HappyOyster is only available on workspace-scoped maas endpoints; configure a"
                + " workspace (DASHSCOPE_WORKSPACE) or an explicit baseUrl pointing at the"
                + " service root");
      }
    } else {
      root = base;
    }
    return root + "/api/v2/apps/happyoyster-1.0-" + mode + "/openapi/v1" + path;
  }

  /** Unwrap {code,message,data}: code 0 maps data; non-zero raises or fills the error envelope. */
  public static <T extends ResponseBase> T unwrap(
      ResponseEnvelope envelope, Class<T> type, boolean raiseOnError) {
    JsonNode body = envelope.getBody();
    String requestId = JsonSupport.requestId(body, envelope.getHeaders());
    if (envelope.getStatusCode() != 200) {
      // Gateway non-2xx under raiseOnError(false): the transport hands back the raw error body
      // (string code) or a synthetic HTTP_<status> frame, not a numeric HappyOyster envelope.
      // Surface it on the response; unreachable under raiseOnError(true) (handleResponse threw).
      T result = newInstance(type, requestId, envelope);
      result.fillEnvelope(
          requestId,
          envelope.getStatusCode(),
          JsonSupport.errorCode(body),
          JsonSupport.errorMessage(body),
          envelope.getHeaders());
      return result;
    }
    if (body == null || !body.hasNonNull("code")) {
      throw shapeFailure("response is not a HappyOyster envelope", requestId, envelope, null);
    }
    int code = body.get("code").asInt();
    String message = body.hasNonNull("message") ? body.get("message").asText() : null;
    if (code != 0) {
      if (raiseOnError) {
        throw Errors.fromBusinessCode(
            String.valueOf(code),
            message,
            requestId,
            JsonSupport.toPlainValue(body),
            envelope.getHeaders());
      }
      T result = newInstance(type, requestId, envelope);
      result.fillEnvelope(
          requestId,
          envelope.getStatusCode(),
          String.valueOf(code),
          message,
          envelope.getHeaders());
      return result;
    }
    JsonNode data = body.get("data");
    if (data == null || data.isNull() || !data.isObject()) {
      throw shapeFailure("success envelope carries no data object", requestId, envelope, null);
    }
    T result;
    try {
      result = JsonSupport.mapper().convertValue(data, type);
    } catch (IllegalArgumentException e) {
      throw shapeFailure(
          "failed to map HappyOyster data: " + e.getMessage(), requestId, envelope, e);
    }
    result.fillEnvelope(requestId, envelope.getStatusCode(), null, null, envelope.getHeaders());
    return result;
  }

  private static <T extends ResponseBase> T newInstance(
      Class<T> type, String requestId, ResponseEnvelope envelope) {
    try {
      return type.getDeclaredConstructor().newInstance();
    } catch (ReflectiveOperationException e) {
      throw shapeFailure("cannot instantiate " + type.getSimpleName(), requestId, envelope, e);
    }
  }

  private static RuntimeException shapeFailure(
      String message, String requestId, ResponseEnvelope envelope, Throwable cause) {
    return Errors.fromCatalogEntry(
        PublicErrorCode.INTERNAL_ERROR,
        message,
        requestId,
        envelope.getBody() == null ? null : JsonSupport.toPlainValue(envelope.getBody()),
        envelope.getHeaders(),
        cause);
  }
}
