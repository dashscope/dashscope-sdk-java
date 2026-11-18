package com.alibaba.dashscope.agentstudio.sandbox.internal;

import com.alibaba.dashscope.agentstudio.sandbox.SandboxApiException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;
import java.util.function.Supplier;

/** Shared platform transport; business response decoding belongs to each facade. */
public final class PlatformHttp implements AutoCloseable {
    public static final String AGENT_PREFIX = "/api/v1/agentstudio/agent-runtime";
    public static final String SANDBOX_PREFIX = "/api/v1/agentstudio/sandbox";
    public static final String FILES_PREFIX = "/api/v1/agentstudio/files";
    private static final String MODEL_PREFIX = "/compatible-mode/v1";
    public static final ObjectMapper JSON = new ObjectMapper();
    public final Duration requestTimeout;
    public final Duration pollInterval;
    private final String base;
    private final Supplier<String> credential;
    private final HttpTransport http;

    public PlatformHttp(
            String baseUrl,
            Supplier<String> credential,
            Duration requestTimeout,
            Duration pollInterval) {
        this.base = resolveBaseUrl(baseUrl);
        this.credential = Objects.requireNonNull(credential, "credential");
        this.requestTimeout = positive(requestTimeout, "requestTimeout");
        this.pollInterval = positive(pollInterval, "pollInterval");
        this.http = new HttpTransport();
    }

    public static String httpBaseUrl(String value, String field) {
        URI uri = URI.create(Java8.strip(required(value, field)));
        if (!("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                || uri.getHost() == null
                || uri.getUserInfo() != null
                || uri.getFragment() != null
                || uri.getQuery() != null) {
            throw new IllegalArgumentException(
                    field
                            + " must be an HTTP(S) base URL with a host and no userinfo, query or"
                            + " fragment");
        }
        return uri.toString().replaceFirst("/+$", "");
    }

    /** 所有业务分面共用平台基础地址，保留 API 路径前的代理路径。 */
    public static String resolveBaseUrl(String baseUrl) {
        String value = httpBaseUrl(baseUrl, "baseUrl");
        for (String prefix : new String[] {AGENT_PREFIX, SANDBOX_PREFIX, FILES_PREFIX, MODEL_PREFIX}) {
            if (value.endsWith(prefix)) {
                return value.substring(0, value.length() - prefix.length());
            }
        }
        return value;
    }

    public static String required(String value, String field) {
        if (value == null || Java8.isBlank(value)) {
            throw new IllegalArgumentException(field + " is required");
        }
        return value;
    }

    public static Duration positive(Duration value, String field) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(field + " must be positive");
        }
        return value;
    }

    public static long wholeSeconds(Duration value, String field) {
        if (positive(value, field).getNano() != 0) {
            throw new IllegalArgumentException(field + " must use whole seconds");
        }
        return value.getSeconds();
    }

    public static String id(String resourceId) {
        String id = required(resourceId, "resource ID");
        if (id.equals(".") || id.equals("..")) {
            throw new IllegalArgumentException("Invalid resource ID");
        }
        return formEncode(id).replace("+", "%20");
    }

    public static String formEncode(String value) {
        try {
            return URLEncoder.encode(value, StandardCharsets.UTF_8.name());
        } catch (UnsupportedEncodingException impossible) {
            throw new AssertionError(impossible);
        }
    }

    public static String string(JsonNode object, String field) {
        JsonNode value = object.path(field);
        if (!value.isTextual() || Java8.isBlank(value.textValue())) {
            throw invalid("Missing response field " + field);
        }
        return value.textValue();
    }

    public static SandboxApiException invalid(String message) {
        return new SandboxApiException(0, "INVALID_RESPONSE", message, null, null);
    }

    public HttpTransport.Request request(String prefix, String path, Duration timeout) {
        String apiKey = credential.get();
        if (apiKey == null
                || apiKey.isEmpty()
                || apiKey.length() > 8192
                || apiKey.chars().anyMatch(ch -> ch <= 32 || ch >= 127 || ch == ',')) {
            throw new IllegalArgumentException("Invalid API key");
        }
        return new HttpTransport.Request(URI.create(base + prefix + path),
                timeout.compareTo(requestTimeout) < 0 ? timeout : requestTimeout)
                .header("Authorization", "Bearer " + apiKey);
    }

    public JsonNode get(String prefix, String path, Duration timeout) {
        return exchange(request(prefix, path, timeout));
    }

    public JsonNode write(
            String method, String prefix, String path, JsonNode body, Duration timeout) {
        HttpTransport.Request request = request(prefix, path, timeout);
        if (body == null) {
            return exchange(request.method(method, null));
        }
        return exchange(
                request.header("Content-Type", "application/json")
                        .method(method, HttpTransport.bytes(body.toString().getBytes(StandardCharsets.UTF_8))));
    }

    /** Agent envelopes, native objects and arrays are decoded by their owning facade. */
    public JsonNode exchange(HttpTransport.Request request) {
        HttpTransport.Response<byte[]> response = send(
                request.header("Accept", "application/json"),
                (status, input) -> HttpTransport.readBytes(input, Integer.MAX_VALUE));
        int status = response.statusCode();
        if (status == 204) {
            return JSON.nullNode();
        }
        JsonNode document;
        try {
            document = JSON.readTree(response.body());
        } catch (IOException failure) {
            if (status < 200 || status >= 300) {
                throw error(status, null, response);
            }
            throw new SandboxApiException(
                    status,
                    "INVALID_RESPONSE",
                    "Invalid JSON response",
                    responseId(null, response),
                    failure);
        }
        if (status < 200 || status >= 300) {
            throw error(status, document, response);
        }
        if (document == null || document.isNull()) {
            throw new SandboxApiException(
                    status,
                    "INVALID_RESPONSE",
                    "Missing JSON response",
                    responseId(document, response),
                    null);
        }
        return document;
    }

    public <T> HttpTransport.Response<T> send(
            HttpTransport.Request request, HttpTransport.ResponseReader<T> reader) {
        try {
            return http.send(request, reader);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw transportFailure(request, "INTERRUPTED", interrupted);
        } catch (IOException failure) {
            throw transportFailure(request, transportErrorCode(failure), failure);
        }
    }

    HttpTransport.Response<InputStream> sendStream(HttpTransport.Request request) {
        try {
            return http.sendStream(request);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw transportFailure(request, "INTERRUPTED", interrupted);
        } catch (IOException failure) {
            throw transportFailure(request, transportErrorCode(failure), failure);
        }
    }

    private static String transportErrorCode(IOException failure) {
        if (failure instanceof HttpTransport.ClosedException) {
            return "CLIENT_CLOSED";
        }
        return failure instanceof SocketTimeoutException ? "REQUEST_TIMEOUT" : "TRANSPORT_ERROR";
    }

    private static SandboxApiException transportFailure(
            HttpTransport.Request request, String readErrorCode, Throwable cause) {
        if (cause instanceof HttpTransport.ClosedException
                && ((HttpTransport.ClosedException) cause).beforeSend()) {
            return new SandboxApiException(0, "CLIENT_CLOSED", "SDK client is closed", null, null);
        }
        // 预签名直传地址包含临时凭据，不将 URL 或原始异常消息带入公开异常。
        if (request.header("Authorization") == null) {
            return new SandboxApiException(
                    0, "WRITE_OUTCOME_UNKNOWN", "External upload outcome unknown", null, null);
        }
        if (request.method().equals("GET")) {
            return new SandboxApiException(0, readErrorCode, "Platform read failed", null, cause);
        }
        return new SandboxApiException(
                0,
                "WRITE_OUTCOME_UNKNOWN",
                "Outcome unknown for " + request.method() + " " + request.uri().getPath(),
                null,
                cause);
    }

    public static SandboxApiException error(
            int status, JsonNode document, HttpTransport.Response<?> response) {
        return error(status, document, response.header("x-request-id"), response.header("x-acs-request-id"));
    }

    public static SandboxApiException error(int status, JsonNode document, String requestId, String acsRequestId) {
        JsonNode body = document == null ? JSON.createObjectNode() : document;
        JsonNode nested = body.path("error");
        return new SandboxApiException(
                status,
                errorText(nested, body, "code", "HTTP_" + status),
                errorText(nested, body, "message", "Platform HTTP " + status),
                responseId(body, requestId, acsRequestId),
                null);
    }

    private static String errorText(JsonNode error, JsonNode body, String field, String fallback) {
        JsonNode value = error.path(field);
        if (!value.isValueNode() || value.isNull() || Java8.isBlank(value.asText())) {
            value = body.path(field);
        }
        return value.isValueNode() && !value.isNull() && !Java8.isBlank(value.asText())
                ? value.asText()
                : fallback;
    }

    private static String responseId(JsonNode body, HttpTransport.Response<?> response) {
        return responseId(body, response.header("x-request-id"), response.header("x-acs-request-id"));
    }

    private static String responseId(JsonNode body, String requestId, String acsRequestId) {
        if (body != null) {
            for (String field : new String[] {"request_id", "requestID", "requestId"}) {
                JsonNode id = body.path(field);
                if (id.isTextual() && !Java8.isBlank(id.textValue())) {
                    return id.textValue();
                }
            }
        }
        return requestId == null ? acsRequestId : requestId;
    }

    @Override
    public void close() {
        http.close();
    }
}
