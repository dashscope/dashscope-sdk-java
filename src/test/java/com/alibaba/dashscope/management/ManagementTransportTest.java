// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.errors.ApiConnectionException;
import com.alibaba.dashscope.errors.ApiTimeoutException;
import com.alibaba.dashscope.errors.BadRequestException;
import com.alibaba.dashscope.errors.DashScopeException;
import com.alibaba.dashscope.errors.PermissionDeniedException;
import com.alibaba.dashscope.errors.RateLimitException;
import com.alibaba.dashscope.errors.ServiceUnavailableException;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

/** MockWebServer tests for the management transport (design §5#3/#4/#6). */
class ManagementTransportTest {
  private MockWebServer server;
  private final List<Long> sleeps = new ArrayList<>();
  private ManagementTransport transport;

  private static final ManagementCredential CREDENTIAL =
      new ManagementCredential("ak-test", "sk-test");

  @BeforeEach
  void setUp() throws IOException {
    server = new MockWebServer();
    server.start();
    transport = newTransport(2, true, () -> CREDENTIAL);
  }

  @AfterEach
  void tearDown() throws IOException {
    transport.close();
    server.shutdown();
  }

  private ManagementTransport newTransport(
      int maxRetries, boolean raiseOnError, CredentialProvider provider) {
    return new ManagementTransport(
        server.url("/").toString(),
        provider,
        Duration.ofSeconds(10),
        maxRetries,
        raiseOnError,
        null,
        sleeps::add);
  }

  private static MockResponse okJson(String json) {
    return new MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody(json);
  }

  private ResponseEnvelope listWorkspaces(Map<String, Object> query, RequestOptions options) {
    return transport.execute("ListWorkspaces", "GET", "/modelstudio/workspaces", query, options);
  }

  @Test
  void signedRequestGoesOnWireVerbatim() throws Exception {
    server.enqueue(
        okJson(
            "{\"success\":true,\"code\":\"200\",\"requestId\":\"r1\","
                + "\"workspaces\":[],\"nextToken\":null}"));
    Map<String, Object> query = new LinkedHashMap<>();
    query.put("nextToken", "abc=+/def~ghi jkl");
    query.put("maxResults", 20);
    ResponseEnvelope envelope = listWorkspaces(query, null);
    // A successful modelstudio call carries code:"200" — it must NOT be treated as an error.
    assertEquals(200, envelope.getStatusCode());
    assertEquals("r1", envelope.getBody().get("requestId").asText());

    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals(
        "/modelstudio/workspaces?maxResults=20&nextToken=abc%3D%2B%2Fdef~ghi%20jkl",
        request.getPath());
    assertTrue(
        request.getHeader("Authorization").startsWith("ACS3-HMAC-SHA256 Credential=ak-test,"));
    assertEquals("ListWorkspaces", request.getHeader("x-acs-action"));
    assertEquals("2026-02-10", request.getHeader("x-acs-version"));
    assertNotNull(request.getHeader("x-acs-date"));
    assertNotNull(request.getHeader("x-acs-signature-nonce"));
    assertNotNull(request.getHeader("x-dashscope-sdk-client"));
    assertTrue(request.getHeader("x-dashscope-sdk-client").endsWith("/management2"));
    assertNotNull(request.getHeader("x-dashscope-sdk-session-id"));
    assertNotNull(request.getHeader("x-dashscope-client-request-id"));
  }

  @Test
  void retriesReuseClientRequestIdAndReSign() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(503).setBody("{}"));
    server.enqueue(okJson("{\"success\":true,\"requestId\":\"r2\",\"workspaces\":[]}"));
    ResponseEnvelope envelope = listWorkspaces(null, null);
    assertEquals(200, envelope.getStatusCode());

    RecordedRequest first = server.takeRequest(5, TimeUnit.SECONDS);
    RecordedRequest second = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals(
        first.getHeader("x-dashscope-client-request-id"),
        second.getHeader("x-dashscope-client-request-id"));
    assertNotEquals(
        first.getHeader("x-acs-signature-nonce"), second.getHeader("x-acs-signature-nonce"));
    assertNotEquals(first.getHeader("Authorization"), second.getHeader("Authorization"));
    // One backoff between the two attempts: 500ms base + up to 25% jitter.
    assertEquals(1, sleeps.size());
    assertTrue(sleeps.get(0) >= 500 && sleeps.get(0) <= 625, "backoff: " + sleeps.get(0));
  }

  @Test
  void credentialResolvedPerAttempt() throws Exception {
    AtomicInteger resolves = new AtomicInteger();
    transport.close();
    transport =
        newTransport(
            2,
            true,
            () -> {
              resolves.incrementAndGet();
              return CREDENTIAL;
            });
    server.enqueue(new MockResponse().setResponseCode(503).setBody("{}"));
    server.enqueue(okJson("{\"success\":true,\"workspaces\":[]}"));
    listWorkspaces(null, null);
    assertEquals(2, resolves.get());
  }

  @Test
  void retryAfterCappedAtMaxBackoff() throws Exception {
    server.enqueue(
        new MockResponse().setResponseCode(429).setHeader("Retry-After", "30").setBody("{}"));
    server.enqueue(okJson("{\"success\":true,\"workspaces\":[]}"));
    listWorkspaces(null, null);
    assertEquals(1, sleeps.size());
    assertEquals(8000L, sleeps.get(0).longValue());
  }

  @Test
  void retryAfterMsHonored() throws Exception {
    server.enqueue(
        new MockResponse().setResponseCode(429).setHeader("Retry-After-ms", "10").setBody("{}"));
    server.enqueue(okJson("{\"success\":true,\"workspaces\":[]}"));
    listWorkspaces(null, null);
    assertEquals(1, sleeps.size());
    assertEquals(10L, sleeps.get(0).longValue());
  }

  @Test
  void xShouldRetryOverridesStatus() throws Exception {
    // 200 + x-should-retry:true retries; 503 + x-should-retry:false does not.
    server.enqueue(
        okJson("{\"success\":true,\"workspaces\":[]}").setHeader("X-Should-Retry", "true"));
    server.enqueue(okJson("{\"success\":true,\"workspaces\":[]}"));
    listWorkspaces(null, null);
    assertEquals(2, server.getRequestCount());

    server.enqueue(
        new MockResponse().setResponseCode(503).setHeader("X-Should-Retry", "false").setBody("{}"));
    assertThrows(ServiceUnavailableException.class, () -> listWorkspaces(null, null));
    assertEquals(3, server.getRequestCount());
  }

  @Test
  void gatewayErrorCrosswalked() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(400)
            .setBody(
                "{\"Code\":\"InvalidParameter.Bad\",\"Message\":\"bad\",\"RequestId\":\"r3\"}"));
    BadRequestException e =
        assertThrows(BadRequestException.class, () -> listWorkspaces(null, null));
    assertEquals("InvalidParameter.Bad", e.getCode());
    assertEquals("r3", e.getRequestId());
    assertEquals(Integer.valueOf(400), e.getStatusCode());
  }

  @Test
  void businessFailureOnHttp200Crosswalked() throws Exception {
    server.enqueue(
        okJson(
            "{\"success\":false,\"code\":\"Throttling.User\",\"message\":\"slow down\","
                + "\"requestId\":\"r4\"}"));
    RateLimitException e = assertThrows(RateLimitException.class, () -> listWorkspaces(null, null));
    assertEquals("Throttling.User", e.getCode());
    assertEquals("r4", e.getRequestId());
  }

  @Test
  void raiseOnErrorFalseReturnsFailedEnvelope() throws Exception {
    transport.close();
    transport = newTransport(0, false, () -> CREDENTIAL);
    server.enqueue(
        new MockResponse()
            .setResponseCode(403)
            .setBody("{\"Code\":\"Forbidden.RAM\",\"Message\":\"no\",\"RequestId\":\"r5\"}"));
    ResponseEnvelope envelope = listWorkspaces(null, null);
    assertEquals(403, envelope.getStatusCode());
    assertEquals("Forbidden.RAM", envelope.getBody().get("Code").asText());
  }

  @Test
  void htmlErrorBackfillsSyntheticFrame() throws Exception {
    transport.close();
    transport = newTransport(0, false, () -> CREDENTIAL);
    server.enqueue(new MockResponse().setResponseCode(502).setBody("<html>Bad Gateway</html>"));
    ResponseEnvelope envelope = listWorkspaces(null, null);
    assertEquals(502, envelope.getStatusCode());
    assertEquals("HTTP_502", envelope.getBody().get("code").asText());
    assertNotNull(envelope.getBody().get("message").asText());
  }

  @Test
  void ownedClientDoesNotFollowCrossOriginRedirects() throws Exception {
    transport.close();
    transport =
        newTransport(
            0, true, () -> new ManagementCredential("ak-test", "sk-test", "sts-test", null));
    try (MockWebServer target = new MockWebServer()) {
      target.start();
      target.enqueue(okJson("{\"success\":true,\"workspaces\":[]}"));
      server.enqueue(
          new MockResponse()
              .setResponseCode(302)
              .setHeader("Location", target.url("/stolen"))
              .setBody("{}"));

      DashScopeException error =
          assertThrows(DashScopeException.class, () -> listWorkspaces(null, null));

      assertEquals(Integer.valueOf(302), error.getStatusCode());
      assertRedirectWasNotFollowed(target);
    }
  }

  @Test
  void injectedClientDoesNotFollowCrossOriginRedirects() throws Exception {
    transport.close();
    OkHttpClient injected = new OkHttpClient();
    transport =
        new ManagementTransport(
            server.url("/").toString(),
            () -> new ManagementCredential("ak-test", "sk-test", "sts-test", null),
            null,
            0,
            false,
            injected,
            sleeps::add);
    try (MockWebServer target = new MockWebServer()) {
      target.start();
      target.enqueue(okJson("{\"success\":true,\"workspaces\":[]}"));
      server.enqueue(
          new MockResponse()
              .setResponseCode(302)
              .setHeader("Location", target.url("/stolen"))
              .setBody("{}"));

      ResponseEnvelope envelope = listWorkspaces(null, null);

      assertEquals(302, envelope.getStatusCode());
      assertEquals("HTTP_302", envelope.getBody().get("code").asText());
      assertRedirectWasNotFollowed(target);
    } finally {
      injected.dispatcher().executorService().shutdown();
      injected.connectionPool().evictAll();
    }
  }

  @Test
  void derivedClientDoesNotFollowCrossOriginRedirects() throws Exception {
    transport.close();
    transport =
        newTransport(
            0, true, () -> new ManagementCredential("ak-test", "sk-test", "sts-test", null));
    ManagementTransport derived =
        transport.derive(
            server.url("/").toString(),
            () -> new ManagementCredential("ak-test", "sk-test", "sts-test", null),
            null,
            0,
            true,
            null);
    try (MockWebServer target = new MockWebServer()) {
      target.start();
      target.enqueue(okJson("{\"success\":true,\"workspaces\":[]}"));
      server.enqueue(
          new MockResponse()
              .setResponseCode(302)
              .setHeader("Location", target.url("/stolen"))
              .setBody("{}"));

      DashScopeException error =
          assertThrows(
              DashScopeException.class,
              () ->
                  derived.execute("ListWorkspaces", "GET", "/modelstudio/workspaces", null, null));

      assertEquals(Integer.valueOf(302), error.getStatusCode());
      assertRedirectWasNotFollowed(target);
    } finally {
      derived.close();
    }
  }

  private void assertRedirectWasNotFollowed(MockWebServer target) throws Exception {
    assertEquals(0, target.getRequestCount());
    assertNull(target.takeRequest(100, TimeUnit.MILLISECONDS));
    RecordedRequest original = server.takeRequest(5, TimeUnit.SECONDS);
    assertNotNull(original.getHeader("Authorization"));
    assertEquals("sts-test", original.getHeader("x-acs-security-token"));
  }

  @Test
  void timeoutMapsToApiTimeoutExceptionWithRequestId() throws Exception {
    transport.close();
    transport = newTransport(0, true, () -> CREDENTIAL);
    server.enqueue(okJson("{\"success\":true}").setBodyDelay(2, TimeUnit.SECONDS));
    ApiTimeoutException e =
        assertThrows(
            ApiTimeoutException.class,
            () ->
                listWorkspaces(
                    null, RequestOptions.builder().timeout(Duration.ofMillis(300)).build()));
    assertNotNull(e.getRequestId());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals(request.getHeader("x-dashscope-client-request-id"), e.getRequestId());
  }

  @Test
  void connectionFailureMapsToApiConnectionException() throws Exception {
    server.shutdown();
    ApiConnectionException e =
        assertThrows(ApiConnectionException.class, () -> listWorkspaces(null, null));
    assertFalse(e instanceof ApiTimeoutException);
    assertNotNull(e.getRequestId());
    assertEquals("sdk.ConnectionError", e.getCode());
  }

  @Test
  void nonReadMethodNeverRetried() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(503).setBody("{}"));
    assertThrows(
        ServiceUnavailableException.class,
        () -> transport.execute("CreateWorkspace", "POST", "/modelstudio/workspaces", null, null));
    assertEquals(1, server.getRequestCount());
    assertTrue(sleeps.isEmpty());
  }

  @Test
  void perCallMaxRetriesOverride() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(503).setBody("{}"));
    assertThrows(
        ServiceUnavailableException.class,
        () -> listWorkspaces(null, RequestOptions.builder().maxRetries(0).build()));
    assertEquals(1, server.getRequestCount());
  }

  @Test
  @SetEnvironmentVariable(key = "DASHSCOPE_DISABLE_SDK_HEADERS", value = "1")
  void sdkHeadersOptOut() throws Exception {
    server.enqueue(okJson("{\"success\":true,\"workspaces\":[]}"));
    listWorkspaces(null, null);
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertNull(request.getHeader("x-dashscope-sdk-client"));
    assertNull(request.getHeader("x-dashscope-sdk-session-id"));
    assertNull(request.getHeader("x-dashscope-client-request-id"));
    // The signature still covers exactly the sent set.
    assertNotNull(request.getHeader("Authorization"));
  }

  @Test
  void callerExtraHeadersAreSigned() throws Exception {
    server.enqueue(okJson("{\"success\":true,\"workspaces\":[]}"));
    listWorkspaces(null, RequestOptions.builder().header("X-Custom", "v1").build());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("v1", request.getHeader("X-Custom"));
    assertTrue(request.getHeader("Authorization").contains("x-custom"));
  }

  @Test
  void permissionDeniedByStatusCode() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(403).setBody("{}"));
    PermissionDeniedException e =
        assertThrows(PermissionDeniedException.class, () -> listWorkspaces(null, null));
    assertEquals(Integer.valueOf(403), e.getStatusCode());
  }
}
