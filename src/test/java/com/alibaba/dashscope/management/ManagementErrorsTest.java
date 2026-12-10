// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Error crosswalk tests (design §5#5): three envelope shapes, the success gate, redaction. */
class ManagementErrorsTest {
  private static JsonNode json(String text) {
    try {
      return JsonSupport.mapper().readTree(text);
    } catch (java.io.IOException e) {
      throw new AssertionError(e);
    }
  }

  @Test
  void healthyModelstudioCode200IsSuccess() {
    ManagementErrors.Envelope envelope =
        ManagementErrors.readEnvelope(json("{\"success\":true,\"code\":\"200\"}"), 200);
    assertTrue(envelope.isSuccess());
  }

  @Test
  void successFlagFalseFailsEvenWithCode200() {
    ManagementErrors.Envelope envelope =
        ManagementErrors.readEnvelope(json("{\"success\":false,\"code\":\"200\"}"), 200);
    assertFalse(envelope.isSuccess());
  }

  @Test
  void non2xxAlwaysFailsRegardlessOfFlag() {
    assertFalse(
        ManagementErrors.readEnvelope(json("{\"success\":true,\"code\":\"200\"}"), 500)
            .isSuccess());
  }

  @Test
  void knownSuccessCodesPassWithoutFlag() {
    for (String code : new String[] {"200", "OK", "Success", "0", ""}) {
      assertTrue(
          ManagementErrors.readEnvelope(json("{\"code\":\"" + code + "\"}"), 200).isSuccess(),
          "code " + code);
    }
    assertTrue(ManagementErrors.readEnvelope(json("{}"), 200).isSuccess());
    assertFalse(ManagementErrors.readEnvelope(json("{\"code\":\"SomeFailure\"}"), 200).isSuccess());
  }

  @Test
  void pascalCaseTokenplanEnvelopeNormalizes() {
    ManagementErrors.Envelope envelope =
        ManagementErrors.readEnvelope(
            json(
                "{\"Code\":\"Throttling.User\",\"Message\":\"slow down\","
                    + "\"RequestId\":\"r-9\",\"Success\":false}"),
            200);
    assertFalse(envelope.isSuccess());
    assertEquals("Throttling.User", envelope.getCode());
    assertEquals("slow down", envelope.getMessage());
    assertEquals("r-9", envelope.getRequestId());
    assertInstanceOf(RateLimitException.class, ManagementErrors.toException(envelope, null));
  }

  @Test
  void gatewayAuthCodeWinsOverHttpStatus() {
    // 404 would normally map to NotFound, but the gateway code says the AK is unknown.
    ManagementErrors.Envelope envelope =
        ManagementErrors.readEnvelope(
            json(
                "{\"Code\":\"InvalidAccessKeyId.NotFound\",\"Message\":\"no such"
                    + " key\",\"RequestId\":\"r\"}"),
            404);
    DashScopeException error = ManagementErrors.toException(envelope, null);
    assertInstanceOf(AuthenticationException.class, error);
    assertEquals("InvalidAccessKeyId.NotFound", error.getCode());
    assertEquals("r", error.getRequestId());
  }

  @Test
  void crosswalkFallsBackToHttpStatus() {
    assertInstanceOf(
        PermissionDeniedException.class,
        ManagementErrors.toException(
            ManagementErrors.readEnvelope(json("{\"code\":\"Odd\"}"), 403), null));
    assertInstanceOf(
        RateLimitException.class,
        ManagementErrors.toException(ManagementErrors.readEnvelope(json("{}"), 429), null));
    assertInstanceOf(
        ServiceUnavailableException.class,
        ManagementErrors.toException(ManagementErrors.readEnvelope(json("{}"), 503), null));
    assertInstanceOf(
        InternalServerException.class,
        ManagementErrors.toException(ManagementErrors.readEnvelope(json("{}"), 500), null));
    assertInstanceOf(
        BadRequestException.class,
        ManagementErrors.toException(ManagementErrors.readEnvelope(json("{}"), 400), null));
    assertInstanceOf(
        NotFoundException.class,
        ManagementErrors.toException(
            ManagementErrors.readEnvelope(json("{\"code\":\"Workspace.NotExist\"}"), 400), null));
  }

  @Test
  void numericFailureCodeDoesNotCrashTheCrosswalk() {
    ManagementErrors.Envelope envelope =
        ManagementErrors.readEnvelope(json("{\"success\":false,\"code\":500}"), 200);
    assertEquals("500", envelope.getCode());
    assertInstanceOf(InternalServerException.class, ManagementErrors.toException(envelope, null));
  }

  @Test
  @SuppressWarnings("unchecked")
  void exceptionBodyAndMessageAreRedacted() {
    ManagementErrors.Envelope envelope =
        ManagementErrors.readEnvelope(
            json(
                "{\"success\":false,\"code\":\"Leak\",\"apiKeyValue\":\"sk-abcdefgh12345678\","
                    + "\"message\":\"key sk-abcdefgh12345678 was rejected\"}"),
            200);
    DashScopeException error = ManagementErrors.toException(envelope, null);
    Map<String, Object> body = (Map<String, Object>) error.getBody();
    assertEquals("***", body.get("apiKeyValue"));
    assertFalse(error.getMessage().contains("sk-abcdefgh12345678"));
    assertFalse(String.valueOf(body).contains("sk-abcdefgh12345678"));
  }

  @Test
  void nullBodyBecomesEmptyEnvelope() {
    ManagementErrors.Envelope envelope = ManagementErrors.readEnvelope(null, 200);
    assertTrue(envelope.isSuccess());
    assertNull(envelope.getCode());
  }
}
