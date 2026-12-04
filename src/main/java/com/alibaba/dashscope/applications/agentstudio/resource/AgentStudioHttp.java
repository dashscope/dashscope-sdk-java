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
 * Thin call helper over the 3.0 {@link HttpTransport} for AgentStudio CRUD paths. Key precedence
 * matches the fork: the param's own key wins, then the caller's override, then the transport's
 * resolved config (env/config-file chain). Param headers ride per-call {@link RequestOptions}; the
 * {@code user-agent} entry (if any) simply wins over the SDK default, as before. Errors are never
 * caught here — the transport already maps both error layers onto the 3.0 unchecked family.
 */
final class AgentStudioHttp {
  /**
   * Module tag for the {@code x-dashscope-sdk-client} telemetry header. The 3.0 interceptor appends
   * its generation marker, reproducing the fork's {@code agentstudio3} value verbatim.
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

  /** Multipart file upload: one {@code file} form part carrying the full content bytes. */
  static ResponseEnvelope postForm(
      HttpTransport transport, String path, String filename, byte[] content, String contentType) {
    String normalizedPath = path.startsWith("/") ? path : "/" + path;
    return transport.executeForm(
        normalizedPath, null, "file", filename, content, contentType, MODULE, RequestOptions.NONE);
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
   * Agentstudio endpoints signal errors through the HTTP status line only — unlike the 2.x
   * inference API, a 2xx body may legitimately carry a top-level {@code error} object as payload
   * (e.g. {@code DeploymentRun.error}). The 3.0 transport's 200-with-business-code layer would
   * misjudge those as failures (status pinned to 200), so recover the envelope instead; non-2xx
   * failures propagate unchanged.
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
    if (!headers.isEmpty()) {
      builder.headers(headers);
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
