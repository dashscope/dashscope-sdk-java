// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.transport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.alibaba.dashscope.ClientOptions;
import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.config.ConfigResolver;
import com.alibaba.dashscope.errors.ApiStatusException;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

/**
 * The data plane must not auto-follow redirects: a custom baseUrl/gateway returning a cross-origin
 * 302 would otherwise replay the request (with X-DashScope-WorkSpace and caller custom headers)
 * against the third-party Location. Mirrors the management-plane guarantees.
 */
@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class HttpTransportRedirectMockTest {
  private MockWebServer server;
  private HttpTransport transport;

  @BeforeEach
  void setUp() throws IOException {
    server = new MockWebServer();
    server.start();
    transport = new HttpTransport(ConfigResolver.resolve(baseOptions().build()));
  }

  @AfterEach
  void tearDown() throws IOException {
    transport.close();
    server.shutdown();
  }

  private ClientOptions.Builder baseOptions() {
    return ClientOptions.builder()
        .apiKey("test-key")
        .baseUrl(server.url("/").toString())
        .workspace("ws-test");
  }

  private ResponseEnvelope get() {
    return transport.executeGet("/tasks", (Map<String, String>) null, "jobs", RequestOptions.NONE);
  }

  private void enqueueCrossOriginRedirect(MockWebServer target) {
    target.enqueue(new MockResponse().setResponseCode(200).setBody("{\"data\":[]}"));
    server.enqueue(
        new MockResponse()
            .setResponseCode(302)
            .setHeader("Location", target.url("/stolen"))
            .setBody("{}"));
  }

  private void assertRedirectWasNotFollowed(MockWebServer target) throws Exception {
    assertEquals(0, target.getRequestCount());
    assertNull(target.takeRequest(100, TimeUnit.MILLISECONDS));
    RecordedRequest original = server.takeRequest(5, TimeUnit.SECONDS);
    assertNotNull(original.getHeader("Authorization"));
    assertEquals("ws-test", original.getHeader("X-DashScope-WorkSpace"));
  }

  @Test
  void ownedClientDoesNotFollowCrossOriginRedirects() throws Exception {
    try (MockWebServer target = new MockWebServer()) {
      target.start();
      enqueueCrossOriginRedirect(target);

      ApiStatusException error = assertThrows(ApiStatusException.class, this::get);

      assertEquals(Integer.valueOf(302), error.getStatusCode());
      assertEquals("HTTP_302", error.getCode());
      assertRedirectWasNotFollowed(target);
    }
  }

  @Test
  void injectedClientDoesNotFollowCrossOriginRedirects() throws Exception {
    transport.close();
    OkHttpClient injected = new OkHttpClient();
    transport =
        new HttpTransport(ConfigResolver.resolve(baseOptions().httpClient(injected).build()));
    try (MockWebServer target = new MockWebServer()) {
      target.start();
      enqueueCrossOriginRedirect(target);

      ApiStatusException error = assertThrows(ApiStatusException.class, this::get);

      assertEquals(Integer.valueOf(302), error.getStatusCode());
      assertEquals("HTTP_302", error.getCode());
      assertRedirectWasNotFollowed(target);
    } finally {
      injected.dispatcher().executorService().shutdown();
      injected.connectionPool().evictAll();
    }
  }

  @Test
  void derivedClientDoesNotFollowCrossOriginRedirects() throws Exception {
    HttpTransport derived = transport.derive(ConfigResolver.resolve(baseOptions().build()));
    try (MockWebServer target = new MockWebServer()) {
      target.start();
      enqueueCrossOriginRedirect(target);

      ApiStatusException error =
          assertThrows(
              ApiStatusException.class,
              () ->
                  derived.executeGet(
                      "/tasks", (Map<String, String>) null, "jobs", RequestOptions.NONE));

      assertEquals(Integer.valueOf(302), error.getStatusCode());
      assertEquals("HTTP_302", error.getCode());
      assertRedirectWasNotFollowed(target);
    } finally {
      derived.close();
    }
  }

  @Test
  void raiseOnErrorFalseSurfacesRedirectAsErrorEnvelope() throws Exception {
    transport.close();
    transport =
        new HttpTransport(ConfigResolver.resolve(baseOptions().raiseOnError(false).build()));
    try (MockWebServer target = new MockWebServer()) {
      target.start();
      enqueueCrossOriginRedirect(target);

      ResponseEnvelope envelope = get();

      assertEquals(302, envelope.getStatusCode());
      assertEquals("HTTP_302", envelope.getBody().get("code").asText());
      assertRedirectWasNotFollowed(target);
    }
  }
}
