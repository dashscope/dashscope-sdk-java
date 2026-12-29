// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.errors.DashScopeException;
import com.alibaba.dashscope.management.types.ApiKey;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Secret-handling tests (design §5#7): SecretValue masking and redaction of raw bodies/logs. */
class ManagementSecurityTest {
  private static final String KEY = "sk-abcdefgh12345678";

  @Test
  void secretValueMasksEveryRenderingButGetValue() {
    SecretValue secret = SecretValue.of(KEY);
    assertEquals(KEY, secret.getValue());
    assertEquals("***5678", secret.masked());
    assertEquals("***5678", secret.toString());
  }

  @Test
  void shortSecretsAreFullyMasked() {
    assertEquals("***", SecretValue.of("short").masked());
    assertEquals("***", Redaction.maskSecret(null));
    assertEquals("***", Redaction.maskSecret("1234567"));
    assertEquals("***5678", Redaction.maskSecret("12345678"));
  }

  @Test
  void secretValueSerializesMaskedAndDeserializesPlaintext() throws Exception {
    String json = JsonSupport.mapper().writeValueAsString(SecretValue.of(KEY));
    assertFalse(json.contains(KEY));
    assertTrue(json.contains("***5678"));
    SecretValue back = JsonSupport.mapper().readValue("\"" + KEY + "\"", SecretValue.class);
    assertEquals(KEY, back.getValue());
  }

  @Test
  void apiKeyModelNeverLeaksTheKeyValue() throws Exception {
    ApiKey key =
        JsonSupport.mapper()
            .readValue(
                "{\"apiKeyId\":5,\"apiKeyValue\":\"" + KEY + "\",\"description\":\"demo\"}",
                ApiKey.class);
    assertEquals(KEY, key.getApiKeyValue().getValue());
    String json = JsonSupport.mapper().writeValueAsString(key);
    assertFalse(json.contains(KEY));
    assertTrue(json.contains("***5678"));
    assertFalse(key.toString().contains(KEY));
  }

  @Test
  @SuppressWarnings("unchecked")
  void redactBodyMasksCredentialFieldsAndTheirEchoes() {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("apiKeyValue", KEY);
    body.put("message", "the key " + KEY + " was rejected");
    Map<String, Object> safe = (Map<String, Object>) Redaction.redactBody(body);
    assertEquals("***", safe.get("apiKeyValue"));
    assertFalse(String.valueOf(safe.get("message")).contains(KEY));
    // The original payload stays intact for successful typed reads.
    assertEquals(KEY, body.get("apiKeyValue"));
  }

  @Test
  void redactTextMasksSkTokensButNotLookalikes() {
    String text = "failed for " + KEY + " on task-123";
    String safe = Redaction.redactText(text);
    assertFalse(safe.contains(KEY));
    assertTrue(safe.contains("***5678"));
    assertTrue(safe.contains("task-123"));
  }

  @Test
  void parseFailureNeverLeaksSecretsInMessageCauseOrHeaders() throws Exception {
    // apiKeyId expects Long; Jackson's InvalidFormatException echoes the raw input value, so a
    // mis-typed key field must not surface the plaintext through the message or the cause chain.
    String body =
        "{\"success\":true,\"apiKey\":{\"apiKeyId\":\""
            + KEY
            + "\","
            + "\"apiKeyValue\":\""
            + KEY
            + "\"}}";
    Map<String, String> headers = new LinkedHashMap<>();
    headers.put("x-request-id", "r1");
    headers.put("SecurityToken", "sts-token-value");
    ResponseEnvelope response =
        new ResponseEnvelope(200, headers, JsonSupport.mapper().readTree(body));
    DashScopeException error =
        assertThrows(
            DashScopeException.class,
            () -> ManagementParse.parseOne(ApiKey.class, response, "apiKey"));
    assertFalse(error.getMessage().contains(KEY));
    for (Throwable t = error; t != null; t = t.getCause()) {
      assertFalse(String.valueOf(t.getMessage()).contains(KEY));
      assertFalse(t.toString().contains(KEY));
    }
    assertEquals("***", error.getHeaders().get("SecurityToken"));
    assertEquals("r1", error.getRequestId());
    // The diagnostic must still name the offending field — redaction, not amputation.
    assertTrue(error.getMessage().contains("apiKeyId"));
  }

  @Test
  void parseFailureRedactsNonSkSecretEchoes() throws Exception {
    // A secret without the sk- shape is only caught by dropping the raw Jackson message, not by
    // the sk- text masker (the sanitized diagnostic keeps locations/types only).
    String secret = "plain-secret-value-123";
    String body = "{\"success\":true,\"apiKey\":{\"apiKeyId\":\"" + secret + "\"}}";
    ResponseEnvelope response =
        new ResponseEnvelope(200, new LinkedHashMap<>(), JsonSupport.mapper().readTree(body));
    DashScopeException error =
        assertThrows(
            DashScopeException.class,
            () -> ManagementParse.parseOne(ApiKey.class, response, "apiKey"));
    for (Throwable t = error; t != null; t = t.getCause()) {
      assertFalse(String.valueOf(t.getMessage()).contains(secret));
      assertFalse(t.toString().contains(secret));
    }
  }

  @Test
  @SuppressWarnings("unchecked")
  void nestedCredentialFieldsAreScrubbed() {
    Map<String, Object> inner = new LinkedHashMap<>();
    inner.put("AccessKeySecret", "super-secret-value");
    inner.put("SecurityToken", "sts-token-value");
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("credential", inner);
    Map<String, Object> safe = (Map<String, Object>) Redaction.redactBody(body);
    Map<String, Object> safeInner = (Map<String, Object>) safe.get("credential");
    assertEquals("***", safeInner.get("AccessKeySecret"));
    assertEquals("***", safeInner.get("SecurityToken"));
  }
}
