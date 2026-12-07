// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.resource;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.applications.agentstudio.base.HalfDuplexParamBase;
import com.alibaba.dashscope.errors.ApiStatusException;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Thin call helper over the 3.0 {@link HttpTransport}. Key precedence matches the fork: the param's
 * own key, then the caller's override, then the transport's resolved config. Errors are never
 * caught here — the transport already maps them onto the 3.0 unchecked family.
 */
final class AgentStudioHttp {
  /**
   * Telemetry module tag; the 3.0 interceptor appends its marker, yielding {@code agentstudio3}.
   */
  static final String MODULE = "agentstudio";

  private AgentStudioHttp() {}

  static ResponseEnvelope post(HttpTransport transport, String path, HalfDuplexParamBase param) {
    return execute(transport, "POST", path, param, null, null);
  }

  static ResponseEnvelope post(
      HttpTransport transport, String path, HalfDuplexParamBase param, String apiKeyOverride) {
    return execute(transport, "POST", path, param, apiKeyOverride, null);
  }

  static ResponseEnvelope put(HttpTransport transport, String path, HalfDuplexParamBase param) {
    return execute(transport, "PUT", path, param, null, null);
  }

  static ResponseEnvelope get(HttpTransport transport, String path, String apiKey) {
    return get(transport, path, apiKey, null);
  }

  static ResponseEnvelope get(
      HttpTransport transport, String path, String apiKey, Map<String, String> headers) {
    return execute(transport, "GET", path, null, apiKey, headers);
  }

  /** Raw-body download (file content): read-timeout bounded, no whole-call timeout. */
  static byte[] getBytes(HttpTransport transport, String path, String apiKey) {
    RequestOptions.Builder builder = RequestOptions.builder();
    if (apiKey != null) {
      builder.apiKey(apiKey);
    }
    String normalizedPath = path.startsWith("/") ? path : "/" + path;
    return transport.executeGetBytes(normalizedPath, MODULE, builder.build());
  }

  /** Multipart file upload. No whole-call timeout (the fork's behavior). */
  static ResponseEnvelope postForm(
      HttpTransport transport, String path, String filename, byte[] content, String contentType) {
    String normalizedPath = path.startsWith("/") ? path : "/" + path;
    return transport.executeForm(
        normalizedPath,
        null,
        "file",
        filename,
        content,
        contentType,
        MODULE,
        RequestOptions.NONE,
        true);
  }

  static ResponseEnvelope delete(HttpTransport transport, String path) {
    return execute(transport, "DELETE", path, null, null, null);
  }

  static ResponseEnvelope delete(
      HttpTransport transport, String path, String apiKey, Map<String, String> headers) {
    return execute(transport, "DELETE", path, null, apiKey, headers);
  }

  private static ResponseEnvelope execute(
      HttpTransport transport,
      String method,
      String path,
      HalfDuplexParamBase param,
      String apiKeyOverride,
      Map<String, String> explicitHeaders) {
    return callWithBusinessLayerGuard(
        () -> executeOnTransport(transport, method, path, param, apiKeyOverride, explicitHeaders));
  }

  /**
   * Agentstudio signals errors via the HTTP status line only; a 2xx body may legitimately carry a
   * top-level {@code error} object (e.g. {@code DeploymentRun.error}). Recover those from the
   * 200-pinned business-code exception; non-2xx failures propagate unchanged.
   */
  private static ResponseEnvelope callWithBusinessLayerGuard(Supplier<ResponseEnvelope> call) {
    try {
      return call.get();
    } catch (ApiStatusException e) {
      if (e.getStatusCode() != null && e.getStatusCode() == 200 && e.getBody() != null) {
        Map<String, String> headers =
            e.getHeaders() != null ? e.getHeaders() : Collections.emptyMap();
        return new ResponseEnvelope(200, headers, JsonSupport.mapper().valueToTree(e.getBody()));
      }
      throw e;
    }
  }

  private static ResponseEnvelope executeOnTransport(
      HttpTransport transport,
      String method,
      String path,
      HalfDuplexParamBase param,
      String apiKeyOverride,
      Map<String, String> explicitHeaders) {
    RequestOptions.Builder builder = RequestOptions.builder();
    String apiKey = param != null ? param.getApiKey() : null;
    if (apiKey == null) {
      apiKey = apiKeyOverride;
    }
    if (apiKey != null) {
      builder.apiKey(apiKey);
    }
    Map<String, String> headers = new LinkedHashMap<>();
    if (param != null && param.getHeaders() != null) {
      headers.putAll(param.getHeaders());
    }
    if (explicitHeaders != null) {
      headers.putAll(explicitHeaders);
    }
    if (param != null && param.isSecurityCheck()) {
      headers.put("X-DashScope-DataInspection", "enable");
    }
    if (!headers.isEmpty()) {
      builder.headers(headers);
    }
    if (param != null && param.getWorkspace() != null && !param.getWorkspace().isEmpty()) {
      builder.workspace(param.getWorkspace());
    }
    if (param != null && Boolean.TRUE.equals(param.getEnableEncrypt())) {
      builder.enableEncryption(true);
    }
    JsonNode body = param != null ? param.getHttpBody() : null;
    String normalizedPath = path.startsWith("/") ? path : "/" + path;
    RequestOptions options = builder.build();
    switch (method) {
      case "GET":
        return transport.executeGet(normalizedPath, null, MODULE, options);
      case "PUT":
        return transport.executePut(normalizedPath, body, MODULE, options);
      case "DELETE":
        return transport.executeDelete(normalizedPath, MODULE, options);
      default:
        return transport.execute(normalizedPath, body, MODULE, options);
    }
  }
}
