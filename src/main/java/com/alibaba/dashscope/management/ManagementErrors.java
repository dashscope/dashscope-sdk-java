// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import com.alibaba.dashscope.errors.AuthenticationException;
import com.alibaba.dashscope.errors.BadRequestException;
import com.alibaba.dashscope.errors.DashScopeException;
import com.alibaba.dashscope.errors.InternalServerException;
import com.alibaba.dashscope.errors.NotFoundException;
import com.alibaba.dashscope.errors.PermissionDeniedException;
import com.alibaba.dashscope.errors.RateLimitException;
import com.alibaba.dashscope.errors.ServiceUnavailableException;
import com.alibaba.dashscope.transport.JsonSupport;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * RAM gateway error crosswalk for the management surface (design §3.2). Three envelope shapes meet
 * here: modelstudio lists answer with a lowercase {@code {code, message, success, requestId,
 * httpStatusCode}} bag, tokenplan ops with a PascalCase {@code {Code, Message, Success, RequestId,
 * HttpStatusCode, Data}} bag, and the aliyun gateway itself rejects bad credentials with {@code
 * {Code, Message, RequestId, Recommend, HostId}} and no success flag at all. {@link #readEnvelope}
 * normalizes all three.
 *
 * <p>The success gate is load-bearing: a <em>successful</em> modelstudio call still carries {@code
 * code: "200"}, so feeding {@code code} straight into {@code ResponseBase} would report a healthy
 * response as an error. Success is decided by {@code success}/{@code Success} first, and only falls
 * back to a known-success code set when neither flag is present; a non-2xx HTTP status always fails
 * regardless of any business flag.
 */
public final class ManagementErrors {
  private ManagementErrors() {}

  private static final Set<String> SUCCESS_CODES =
      new HashSet<>(Arrays.asList("200", "OK", "Success", "0", ""));
  private static final Set<String> AUTH_CODES =
      new HashSet<>(
          Arrays.asList(
              "InvalidAccessKeyId",
              "InvalidAccessKeyId.NotFound",
              "InvalidAccessKeyId.Inactive",
              "SignatureDoesNotMatch",
              "InvalidSecurityToken",
              "InvalidSecurityToken.Expired",
              "InvalidSecurityToken.MismatchWithAccessKey",
              "MissingSecurityToken"));
  private static final Set<String> FORBIDDEN_CODES =
      new HashSet<>(Arrays.asList("Forbidden", "Forbidden.RAM", "NoPermission", "NotAuthorized"));

  /** Normalized response envelope, independent of wire casing. */
  public static final class Envelope {
    private final boolean success;
    private final String code;
    private final String message;
    private final String requestId;
    private final int statusCode;
    private final JsonNode body;

    Envelope(
        boolean success,
        String code,
        String message,
        String requestId,
        int statusCode,
        JsonNode body) {
      this.success = success;
      this.code = code;
      this.message = message;
      this.requestId = requestId;
      this.statusCode = statusCode;
      this.body = body;
    }

    public boolean isSuccess() {
      return success;
    }

    public String getCode() {
      return code;
    }

    public String getMessage() {
      return message;
    }

    public String getRequestId() {
      return requestId;
    }

    public int getStatusCode() {
      return statusCode;
    }

    public JsonNode getBody() {
      return body;
    }
  }

  /** Normalize a modelstudio / tokenplan / gateway body into one shape; non-object bodies → {}. */
  public static Envelope readEnvelope(JsonNode body, int statusCode) {
    if (body == null || !body.isObject()) {
      body = JsonSupport.mapper().createObjectNode();
    }
    JsonNode successFlag = body.get("success");
    if (successFlag == null) {
      successFlag = body.get("Success");
    }
    String code = firstNonEmpty(textOrNull(body, "code"), textOrNull(body, "Code"));
    String message = firstNonEmpty(textOrNull(body, "message"), textOrNull(body, "Message"));
    String requestId = firstNonEmpty(textOrNull(body, "requestId"), textOrNull(body, "RequestId"));
    boolean success = isSuccess(successFlag, code, statusCode);
    return new Envelope(success, code, message, requestId, statusCode, body);
  }

  private static boolean isSuccess(JsonNode successFlag, String code, int statusCode) {
    if (statusCode < 200 || statusCode >= 300) {
      return false;
    }
    if (successFlag != null && successFlag.isBoolean()) {
      return successFlag.asBoolean();
    }
    return code == null || SUCCESS_CODES.contains(code);
  }

  /**
   * Build the SDK exception matching a failed envelope. Body, message, code, request id and headers
   * are redacted before they enter the exception (design §3.3).
   */
  public static DashScopeException toException(Envelope envelope, Map<String, String> headers) {
    Map<String, Object> unsafe = new LinkedHashMap<>();
    unsafe.put("body", JsonSupport.toPlainValue(envelope.getBody()));
    unsafe.put("message", envelope.getMessage());
    unsafe.put("code", envelope.getCode());
    unsafe.put("request_id", envelope.getRequestId());
    unsafe.put("headers", headers == null ? new LinkedHashMap<>() : headers);
    @SuppressWarnings("unchecked")
    Map<String, Object> safe = (Map<String, Object>) Redaction.redactBody(unsafe);
    String message = (String) safe.get("message");
    if (message == null || message.isEmpty()) {
      message = "management request failed";
    }
    @SuppressWarnings("unchecked")
    Map<String, String> safeHeaders = (Map<String, String>) safe.get("headers");
    return factoryFor(envelope.getCode(), envelope.getStatusCode())
        .create(
            message,
            (String) safe.get("code"),
            envelope.getStatusCode(),
            (String) safe.get("request_id"),
            safe.get("body"),
            safeHeaders);
  }

  @FunctionalInterface
  private interface Factory {
    DashScopeException create(
        String message,
        String code,
        Integer statusCode,
        String requestId,
        Object body,
        Map<String, String> headers);
  }

  private static Factory factoryFor(String code, int statusCode) {
    Factory byCode = classByCode(code == null ? "" : code);
    if (byCode != null) {
      return byCode;
    }
    switch (statusCode) {
      case 401:
        return AuthenticationException::new;
      case 403:
        return PermissionDeniedException::new;
      case 404:
        return NotFoundException::new;
      case 429:
        return RateLimitException::new;
      case 503:
        return ServiceUnavailableException::new;
      default:
        if (statusCode >= 500) {
          return InternalServerException::new;
        }
        if (statusCode >= 400) {
          return BadRequestException::new;
        }
        return InternalServerException::new;
    }
  }

  private static Factory classByCode(String code) {
    // Numeric codes were coerced to strings in readEnvelope, so the crosswalk never crashes on
    // a failure envelope carrying e.g. code: 500.
    if (code.startsWith("Throttling")) {
      return RateLimitException::new;
    }
    if (AUTH_CODES.contains(code)) {
      return AuthenticationException::new;
    }
    if (FORBIDDEN_CODES.contains(code)) {
      return PermissionDeniedException::new;
    }
    if (code.endsWith("NotExist") || code.contains("NotFound")) {
      return NotFoundException::new;
    }
    if (code.startsWith("InvalidParameter")) {
      return BadRequestException::new;
    }
    return null;
  }

  private static String textOrNull(JsonNode body, String field) {
    JsonNode node = body.get(field);
    return node == null || node.isNull() ? null : node.asText();
  }

  private static String firstNonEmpty(String first, String second) {
    if (first != null && !first.isEmpty()) {
      return first;
    }
    return second != null && !second.isEmpty() ? second : null;
  }
}
