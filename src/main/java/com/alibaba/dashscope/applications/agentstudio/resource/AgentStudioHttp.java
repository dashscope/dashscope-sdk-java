// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.resource;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.applications.agentstudio.base.HalfDuplexParamBase;
import com.alibaba.dashscope.transport.AgentStudioTransport;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/** Per-call credentials and headers for AgentStudio management requests. */
final class AgentStudioHttp {
  private AgentStudioHttp() {}

  static IllegalArgumentException encryptionUnsupported() {
    return new IllegalArgumentException(
        "AgentStudio does not support application-layer request encryption");
  }

  static CompletableFuture<ResponseEnvelope> post(
      AgentStudioTransport transport, String path, HalfDuplexParamBase param) {
    return execute(transport, "POST", path, param, null, null);
  }

  static CompletableFuture<ResponseEnvelope> put(
      AgentStudioTransport transport, String path, HalfDuplexParamBase param) {
    return execute(transport, "PUT", path, param, null, null);
  }

  static CompletableFuture<ResponseEnvelope> get(
      AgentStudioTransport transport, String path, String apiKey, Map<String, String> headers) {
    return execute(transport, "GET", path, null, apiKey, headers);
  }

  static CompletableFuture<ResponseEnvelope> delete(
      AgentStudioTransport transport, String path, String apiKey, Map<String, String> headers) {
    return execute(transport, "DELETE", path, null, apiKey, headers);
  }

  private static CompletableFuture<ResponseEnvelope> execute(
      AgentStudioTransport transport,
      String method,
      String path,
      HalfDuplexParamBase param,
      String apiKeyOverride,
      Map<String, String> explicitHeaders) {
    try {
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
        // Caller-set headers win (the fork applied customHeaders last).
        headers.putIfAbsent("X-DashScope-DataInspection", "enable");
      }
      if (!headers.isEmpty()) {
        builder.headers(headers);
      }
      if (param != null && param.getWorkspace() != null && !param.getWorkspace().isEmpty()) {
        builder.workspace(param.getWorkspace());
      }
      if (param != null && Boolean.TRUE.equals(param.getEnableEncrypt())) {
        throw encryptionUnsupported();
      }
      JsonNode body = param != null ? param.getHttpBodyNode() : null;
      String normalizedPath = path.startsWith("/") ? path : "/" + path;
      RequestOptions options = builder.build();
      return transport.json(method, normalizedPath, body, options);
    } catch (RuntimeException e) {
      return AsyncHelper.failedFuture(e);
    }
  }
}
