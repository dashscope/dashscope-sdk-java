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

import com.alibaba.dashscope.applications.cmaas.utils.CmaasHttpClientFactory;
import com.alibaba.dashscope.applications.cmaas.utils.HeaderUtils;
import com.alibaba.dashscope.applications.cmaas.utils.Json;
import com.alibaba.dashscope.errors.ApiStatusException;
import com.alibaba.dashscope.transport.RequestTags;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.annotations.SerializedName;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import okhttp3.Call;
import okhttp3.Headers;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * DashScope HTTP gateway envelope handling using OkHttp (aligned with dashscope-sdk-java's HTTP
 * stack). A shared {@link OkHttpClient} provides a connection pool so repeated
 * negotiation/inference requests reuse TCP connections instead of opening fresh ones per call.
 */
final class HttpGateway {

  static final String SESSION_ID_HEADER = "X-DashScope-SessionId";
  static final String SDK_USER_AGENT_HEADER = "X-DashScope-CMaaS-User-Agent";

  private static final MediaType JSON_MEDIA = MediaType.get("application/json; charset=utf-8");

  static final int DEFAULT_CONNECT_TIMEOUT_MS = 30_000;
  static final int DEFAULT_READ_TIMEOUT_MS = 3_600_000;
  static final int NEGOTIATION_TIMEOUT_MS = 30_000;
  /** Cap on gateway error bodies read from a failed stream open (mirrors Go's 4 KiB limit). */
  static final int ERROR_BODY_LIMIT = 4096;

  /** Placeholder payload when a stream ends in error without a usable error body. */
  static final String STREAM_ENDED_WITHOUT_ERROR_PAYLOAD = "stream ended without an error payload";

  /** Default gateway baseline (30s connect / 1h read) over the SDK default transport. */
  static final OkHttpClient BASE_CLIENT = gatewayClient(CmaasHttpClientFactory.getOkHttpClient());

  /** Derives the gateway baseline (default timeouts, retries) from a caller-supplied transport. */
  static OkHttpClient gatewayClient(OkHttpClient base) {
    OkHttpClient effective = base != null ? base : CmaasHttpClientFactory.getOkHttpClient();
    return effective
        .newBuilder()
        .connectTimeout(DEFAULT_CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .readTimeout(DEFAULT_READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(true)
        .build();
  }

  private HttpGateway() {}

  static class GatewayHttpRequest {
    @SerializedName("task")
    String task;

    @SerializedName("model")
    String model;

    @SerializedName("input")
    Map<String, Object> input;

    @SerializedName("parameters")
    Map<String, Object> parameters;
  }

  static class GatewayHttpResponse {
    @SerializedName("request_id")
    String requestId;

    @SerializedName("output")
    JsonElement output;

    @SerializedName("usage")
    JsonElement usage;
  }

  static class GatewayHttpErrorResponse {
    @SerializedName("code")
    String code;

    @SerializedName("message")
    String message;

    @SerializedName("request_id")
    String requestId;

    @SerializedName("requestId")
    String legacyRequestId;
  }

  /** Maps a sealed envelope onto the gateway POST body fields. */
  static GatewayHttpRequest encryptedRequest(JsonObject encrypted) {
    GatewayHttpRequest request = new GatewayHttpRequest();
    request.task = EncryptedInferenceTransformer.field(encrypted, "task");
    request.model = EncryptedInferenceTransformer.field(encrypted, "model");
    JsonElement input = encrypted.get("input");
    request.input =
        input == null || !input.isJsonObject() ? null : Json.toMap(input.getAsJsonObject());
    JsonElement parameters = encrypted.get("parameters");
    request.parameters =
        parameters == null || !parameters.isJsonObject()
            ? null
            : Json.toMap(parameters.getAsJsonObject());
    return request;
  }

  static GatewayHttpRequest requestFromMessage(DashScopeMessage message) {
    if (message == null) {
      return null;
    }
    GatewayHttpRequest request = new GatewayHttpRequest();
    request.task = message.payload.task;
    request.model = message.payload.model;
    request.input = message.payload.input;
    request.parameters = message.payload.parameters;
    return request;
  }

  static GatewayHttpResponse post(
      OkHttpClient gatewayBase,
      String endpoint,
      String apiKey,
      String sessionId,
      Headers extraHeaders,
      GatewayHttpRequest request) {
    return post(
        gatewayBase,
        endpoint,
        apiKey,
        sessionId,
        extraHeaders,
        request,
        DEFAULT_CONNECT_TIMEOUT_MS,
        DEFAULT_READ_TIMEOUT_MS);
  }

  static GatewayHttpResponse post(
      String endpoint,
      String apiKey,
      String sessionId,
      Headers extraHeaders,
      GatewayHttpRequest request) {
    return post(
        BASE_CLIENT,
        endpoint,
        apiKey,
        sessionId,
        extraHeaders,
        request,
        DEFAULT_CONNECT_TIMEOUT_MS,
        DEFAULT_READ_TIMEOUT_MS);
  }

  static GatewayHttpResponse post(
      String endpoint,
      String apiKey,
      String sessionId,
      Headers extraHeaders,
      GatewayHttpRequest request,
      int connectTimeoutMs,
      int readTimeoutMs) {
    return post(
        BASE_CLIENT,
        endpoint,
        apiKey,
        sessionId,
        extraHeaders,
        request,
        connectTimeoutMs,
        readTimeoutMs);
  }

  static GatewayHttpResponse post(
      OkHttpClient gatewayBase,
      String endpoint,
      String apiKey,
      String sessionId,
      Headers extraHeaders,
      GatewayHttpRequest request,
      int connectTimeoutMs,
      int readTimeoutMs) {
    OkHttpClient client = clientFor(gatewayBase, connectTimeoutMs, readTimeoutMs);
    Request httpRequest = buildRequest(endpoint, apiKey, sessionId, extraHeaders, request, false);
    try (Response response = client.newCall(httpRequest).execute()) {
      byte[] body = readBytes(response.body());
      if (response.code() != 200) {
        throw gatewayError(response.code(), body, response.headers());
      }
      GatewayHttpResponse resp;
      try {
        resp =
            Json.gson()
                .fromJson(new String(body, StandardCharsets.UTF_8), GatewayHttpResponse.class);
      } catch (RuntimeException e) {
        throw CmaasErrors.withRequestId(
            CmaasErrors.of("failed to decode HTTP response: " + CmaasErrors.message(e), e),
            gatewayRequestId("", response.headers()));
      }
      resp.requestId = gatewayRequestId(resp.requestId, response.headers());
      return resp;
    } catch (java.net.SocketTimeoutException e) {
      throw new NegotiationTimeoutException("HTTP request timed out: " + CmaasErrors.message(e), e);
    } catch (IOException e) {
      throw CmaasErrors.of("failed to send HTTP request: " + CmaasErrors.message(e), e);
    }
  }

  /** Opens a streaming SSE response. Caller owns {@link StreamResponse} and must close it. */
  static StreamResponse openStream(
      OkHttpClient gatewayBase,
      String endpoint,
      String apiKey,
      String sessionId,
      Headers extraHeaders,
      GatewayHttpRequest request) {
    return openStream(
        gatewayBase,
        endpoint,
        apiKey,
        sessionId,
        extraHeaders,
        request,
        DEFAULT_CONNECT_TIMEOUT_MS,
        DEFAULT_READ_TIMEOUT_MS);
  }

  /** Opens a streaming SSE response. Caller owns {@link StreamResponse} and must close it. */
  static StreamResponse openStream(
      String endpoint,
      String apiKey,
      String sessionId,
      Headers extraHeaders,
      GatewayHttpRequest request) {
    return openStream(
        BASE_CLIENT,
        endpoint,
        apiKey,
        sessionId,
        extraHeaders,
        request,
        DEFAULT_CONNECT_TIMEOUT_MS,
        DEFAULT_READ_TIMEOUT_MS);
  }

  static StreamResponse openStream(
      String endpoint,
      String apiKey,
      String sessionId,
      Headers extraHeaders,
      GatewayHttpRequest request,
      int connectTimeoutMs,
      int readTimeoutMs) {
    return openStream(
        BASE_CLIENT,
        endpoint,
        apiKey,
        sessionId,
        extraHeaders,
        request,
        connectTimeoutMs,
        readTimeoutMs);
  }

  static StreamResponse openStream(
      OkHttpClient gatewayBase,
      String endpoint,
      String apiKey,
      String sessionId,
      Headers extraHeaders,
      GatewayHttpRequest request,
      int connectTimeoutMs,
      int readTimeoutMs) {
    OkHttpClient client = clientFor(gatewayBase, connectTimeoutMs, readTimeoutMs);
    Request httpRequest = buildRequest(endpoint, apiKey, sessionId, extraHeaders, request, true);
    Call call = client.newCall(httpRequest);
    Response response;
    try {
      response = call.execute();
    } catch (java.net.SocketTimeoutException e) {
      throw new NegotiationTimeoutException("HTTP request timed out: " + CmaasErrors.message(e), e);
    } catch (IOException e) {
      throw CmaasErrors.of("failed to send HTTP stream request: " + CmaasErrors.message(e), e);
    }
    String contentType = response.header("Content-Type");
    boolean responseIsSse =
        contentType != null && contentType.toLowerCase().startsWith("text/event-stream");
    if (response.code() != 200 && !responseIsSse) {
      int status = response.code();
      Headers responseHeaders = response.headers();
      byte[] body;
      try {
        body = readBytesLimited(response.body(), ERROR_BODY_LIMIT);
      } finally {
        // Always release the connection, even if reading the (bounded) body threw.
        response.close();
      }
      throw gatewayError(status, body, responseHeaders);
    }
    ResponseBody responseBody = response.body();
    BufferedReader reader =
        new BufferedReader(
            new InputStreamReader(
                responseBody == null
                    ? new java.io.ByteArrayInputStream(new byte[0])
                    : responseBody.byteStream(),
                StandardCharsets.UTF_8));
    StreamResponse sr = new StreamResponse();
    sr.call = call;
    sr.response = response;
    sr.reader = reader;
    return sr;
  }

  /** Wraps an OkHttp streaming response for the transport's SSE reader. */
  static final class StreamResponse {
    Call call;
    Response response;
    BufferedReader reader;

    BufferedReader reader() {
      return reader;
    }

    Headers headers() {
      return response.headers();
    }

    void close() {
      // Cancel the call FIRST: it closes the underlying socket and unblocks any thread
      // parked in reader.readLine() — this mirrors Go's request-context cancellation.
      // Closing response/reader alone does NOT interrupt an in-flight read, and
      // BufferedReader.close() would deadlock against the reading thread's monitor.
      if (call != null) {
        call.cancel();
      }
      try {
        response.close();
      } catch (RuntimeException ignored) {
        // ignore
      }
      try {
        reader.close();
      } catch (IOException | RuntimeException ignored) {
        // ignore
      }
    }
  }

  private static OkHttpClient clientFor(OkHttpClient gatewayBase, int connectMs, int readMs) {
    if (connectMs == DEFAULT_CONNECT_TIMEOUT_MS && readMs == DEFAULT_READ_TIMEOUT_MS) {
      return gatewayBase;
    }
    // newBuilder() shares the underlying connection pool — cheap per-timeout client.
    return gatewayBase
        .newBuilder()
        .connectTimeout(connectMs, TimeUnit.MILLISECONDS)
        .readTimeout(readMs, TimeUnit.MILLISECONDS)
        .build();
  }

  private static Request buildRequest(
      String endpoint,
      String apiKey,
      String sessionId,
      Headers extraHeaders,
      GatewayHttpRequest request,
      boolean stream) {
    byte[] body = Json.toJsonBytes(request);
    Request.Builder builder =
        new Request.Builder()
            .url(endpoint)
            .tag(RequestTags.NoRetry.class, RequestTags.NoRetry.INSTANCE)
            .post(RequestBody.create(body, JSON_MEDIA))
            .header("Authorization", "Bearer " + apiKey)
            .header("Content-Type", "application/json")
            .header("User-Agent", SdkUserAgent.USER_AGENT)
            .header(SDK_USER_AGENT_HEADER, SdkUserAgent.USER_AGENT)
            .header(SESSION_ID_HEADER, sessionId == null ? "" : sessionId);
    if (stream) {
      builder.header("Accept", "text/event-stream");
      builder.header("X-DashScope-SSE", "enable");
    }
    applyExtraHeaders(builder, extraHeaders);
    return builder.build();
  }

  /**
   * Builds the transport-independent request spec the engine hands to its host: same headers as
   * {@link #buildRequest} but no OkHttp types, so any HTTP stack can send it.
   */
  static HttpRequest buildSpec(
      String endpoint,
      String apiKey,
      String sessionId,
      Headers extraHeaders,
      GatewayHttpRequest request,
      boolean stream,
      int connectTimeoutMs,
      int readTimeoutMs) {
    byte[] body = Json.toJsonBytes(request);
    Map<String, List<String>> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    headers.put("Authorization", Collections.singletonList("Bearer " + apiKey));
    headers.put("Content-Type", Collections.singletonList("application/json"));
    headers.put("User-Agent", Collections.singletonList(SdkUserAgent.USER_AGENT));
    headers.put(SDK_USER_AGENT_HEADER, Collections.singletonList(SdkUserAgent.USER_AGENT));
    headers.put(SESSION_ID_HEADER, Collections.singletonList(sessionId == null ? "" : sessionId));
    if (stream) {
      headers.put("Accept", Collections.singletonList("text/event-stream"));
      headers.put("X-DashScope-SSE", Collections.singletonList("enable"));
    }
    if (extraHeaders != null) {
      for (String name : extraHeaders.names()) {
        // TreeMap replaces case-insensitively while retaining the first spelling of each name.
        headers.put(name, new ArrayList<>(extraHeaders.values(name)));
      }
    }
    return HttpRequest.builder()
        .url(endpoint)
        .headers(headers)
        .body(body)
        .connectTimeoutMs(connectTimeoutMs)
        .readTimeoutMs(readTimeoutMs)
        .build();
  }

  /**
   * Configured headers replace default/caller values, preserving all configured values (Go parity).
   */
  static void applyExtraHeaders(Request.Builder builder, Headers extraHeaders) {
    if (extraHeaders == null) return;
    for (String name : extraHeaders.names()) {
      builder.removeHeader(name);
      for (String value : extraHeaders.values(name)) builder.addHeader(name, value);
    }
  }

  static DashScopeMessage messageFromGatewayResponse(GatewayHttpResponse response) {
    if (response == null) {
      return null;
    }
    DashScopeMessage.DashScopeHeader header = new DashScopeMessage.DashScopeHeader();
    header.statusCode = 200;
    header.statusName = "Success";
    DashScopeMessage.DashScopePayload payload = new DashScopeMessage.DashScopePayload();
    payload.output = response.output;
    payload.usage = response.usage;
    return new DashScopeMessage(header, payload);
  }

  static ApiStatusException gatewayError(int statusCode, byte[] body, Headers headers) {
    String trimmed = body == null ? "" : new String(body, StandardCharsets.UTF_8).trim();
    String payload = trimmed;
    if (payload.startsWith("data:")) {
      payload = payload.substring("data:".length()).trim();
    }
    try {
      GatewayHttpErrorResponse error =
          Json.gson().fromJson(payload, GatewayHttpErrorResponse.class);
      if (error != null
          && ((error.code != null && !error.code.isEmpty())
              || (error.message != null && !error.message.isEmpty()))) {
        String message = error.message == null || error.message.isEmpty() ? payload : error.message;
        int code = statusCode;
        if (code == 0) {
          code = Inference.statusCodeForErrorCode(error.code);
        }
        if (code == 0) {
          code = 500;
        }
        String requestId =
            error.requestId == null || error.requestId.isEmpty()
                ? error.legacyRequestId
                : error.requestId;
        requestId = gatewayRequestId(requestId, headers);
        return CmaasErrors.of(code, error.code, message, requestId);
      }
    } catch (RuntimeException ignored) {
      // fall through
    }
    int code = statusCode == 0 ? 500 : statusCode;
    return CmaasErrors.of(
        code,
        null,
        "HTTP gateway returned status " + code + ": " + trimmed,
        gatewayRequestId("", headers));
  }

  static Throwable decryptGatewayError(Throwable error, byte[] sessionKey) {
    if (!(error instanceof ApiStatusException)) {
      return error;
    }
    ApiStatusException apiError = (ApiStatusException) error;
    String message = apiError.getMessage();
    if (message == null || !message.startsWith(Inference.ENCRYPTED_BACKEND_ERROR_STATUS_PREFIX)) {
      return apiError;
    }
    String encrypted = message.substring(Inference.ENCRYPTED_BACKEND_ERROR_STATUS_PREFIX.length());
    try {
      String plaintext = ContentCrypto.decryptContent(encrypted, sessionKey);
      return new ApiStatusException(
          plaintext,
          apiError.getCode(),
          apiError.getStatusCode(),
          apiError.getRequestId(),
          apiError.getBody(),
          apiError.getHeaders(),
          apiError.getCause());
    } catch (ApiStatusException e) {
      return new ApiStatusException(
          "failed to decrypt HTTP gateway error: " + CmaasErrors.message(e),
          apiError.getCode(),
          apiError.getStatusCode(),
          apiError.getRequestId(),
          apiError.getBody(),
          apiError.getHeaders(),
          e);
    }
  }

  /**
   * Resolves the status carried by an SSE error: an explicit event/commented status wins, otherwise
   * the outer HTTP status is used (mirrors Go's {@code readDashScopeHTTPStreamEvent}).
   */
  static int streamErrorStatus(int eventStatusCode, int httpStatusCode) {
    if (eventStatusCode >= 400) {
      return eventStatusCode;
    }
    return httpStatusCode >= 400 ? httpStatusCode : 0;
  }

  /**
   * Builds and decrypts the gateway error for an SSE error frame or a stream that ended on an HTTP
   * error. Some gateways omit the SSE error markers on an HTTP error response, so any frame on a
   * stream whose HTTP status is {@code >= 400} is an error payload; {@code [DONE]} is not a success
   * in that case.
   */
  static Throwable streamError(int statusCode, String data, Headers headers, byte[] sessionKey) {
    String payload = "[DONE]".equals(data) ? STREAM_ENDED_WITHOUT_ERROR_PAYLOAD : data;
    byte[] body = payload == null ? new byte[0] : payload.getBytes(StandardCharsets.UTF_8);
    return decryptGatewayError(gatewayError(statusCode, body, headers), sessionKey);
  }

  static String gatewayRequestId(String bodyRequestId, Headers headers) {
    if (bodyRequestId != null && !bodyRequestId.isEmpty()) {
      return bodyRequestId;
    }
    if (headers == null) {
      return "";
    }
    String requestId = HeaderUtils.firstValue(headers, "X-Request-Id");
    if (requestId != null && !requestId.isEmpty()) {
      return requestId;
    }
    String dashScopeRequestId = HeaderUtils.firstValue(headers, "X-DashScope-RequestId");
    return dashScopeRequestId == null ? "" : dashScopeRequestId;
  }

  /**
   * Converts host-supplied response headers; peer values may be non-ASCII, so add them leniently.
   */
  static Headers headersOf(Map<String, List<String>> values) {
    Headers.Builder builder = new Headers.Builder();
    if (values == null) {
      return builder.build();
    }
    for (Map.Entry<String, List<String>> entry : values.entrySet()) {
      String name = entry.getKey();
      List<String> entryValues = entry.getValue();
      // HttpURLConnection uses a null name for the status line; lenient peers may also omit names.
      if (!HeaderUtils.isValidHttpHeaderName(name) || entryValues == null) {
        continue;
      }
      for (String value : entryValues) {
        if (value != null) {
          builder.addUnsafeNonAscii(name, value);
        }
      }
    }
    return builder.build();
  }

  private static byte[] readBytes(ResponseBody body) {
    if (body == null) {
      return new byte[0];
    }
    try {
      return body.bytes();
    } catch (IOException e) {
      throw CmaasErrors.of("failed to read HTTP response: " + CmaasErrors.message(e), e);
    }
  }

  /** Reads at most {@code limit} bytes from the body (for error payloads). */
  private static byte[] readBytesLimited(ResponseBody body, int limit) {
    if (body == null) {
      return new byte[0];
    }
    try {
      okio.BufferedSource source = body.source();
      okio.Buffer buffer = new okio.Buffer();
      while (buffer.size() < limit) {
        long read = source.read(buffer, limit - buffer.size());
        if (read == -1) {
          break;
        }
      }
      return buffer.readByteArray();
    } catch (IOException e) {
      throw CmaasErrors.of("failed to read HTTP response: " + CmaasErrors.message(e), e);
    }
  }
}
