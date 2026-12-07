// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.applications.agentstudio.sandbox.internal.HttpTransport;
import com.alibaba.dashscope.config.ConfigResolver;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okhttp3.mockwebserver.SocketPolicy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.ClearSystemProperty;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

/** Wire-parity and lifecycle pins for the core-backed sandbox transport adapter. */
class SandboxHttpTransportTest {
  private MockWebServer server;
  private HttpTransport http;

  @BeforeEach
  void setUp() throws IOException {
    server = new MockWebServer();
    server.start();
    http = new HttpTransport();
  }

  @AfterEach
  void tearDown() throws IOException {
    http.close();
    server.shutdown();
  }

  private HttpTransport.Request request(String path, Duration timeout) {
    return new HttpTransport.Request(server.url(path).uri(), timeout);
  }

  @Test
  void deadlineExpiresAsSocketTimeout() {
    server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE));
    assertThrows(
        SocketTimeoutException.class,
        () ->
            http.send(
                request("/slow", Duration.ofMillis(300)),
                (status, input) -> HttpTransport.readBytes(input, 1024)));
  }

  @Test
  void closeCancelsInFlightAndRejectsNewRequests() throws Exception {
    server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE));
    AtomicReference<Throwable> failure = new AtomicReference<>();
    Thread worker =
        new Thread(
            () -> {
              try {
                http.send(
                    request("/hang", Duration.ofSeconds(60)),
                    (status, input) -> HttpTransport.readBytes(input, 1024));
              } catch (Throwable t) {
                failure.set(t);
              }
            });
    worker.start();
    Thread.sleep(300);
    http.close();
    worker.join(5000);
    assertFalse(worker.isAlive());
    assertTrue(failure.get() instanceof IOException);
    assertThrows(
        HttpTransport.ClosedException.class,
        () ->
            http.send(
                request("/after", Duration.ofSeconds(5)),
                (status, input) -> HttpTransport.readBytes(input, 1024)));
  }

  @Test
  void retryAfterSuppressedForOkHttpButKeptForCaller() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(503).setHeader("Retry-After", "7"));
    HttpTransport.Response<byte[]> response =
        http.send(
            request("/busy", Duration.ofSeconds(5)),
            (status, input) -> HttpTransport.readBytes(input, 1024));
    assertEquals(503, response.statusCode());
    // Original headers stay visible to the caller; OkHttp must not issue an internal follow-up.
    assertEquals("7", response.header("Retry-After"));
    assertEquals(1, server.getRequestCount());
  }

  @Test
  void telemetryAttachedWithoutAuthorization() throws Exception {
    server.enqueue(new MockResponse().setBody("{}"));
    http.send(
        request("/external", Duration.ofSeconds(5)),
        (status, input) -> HttpTransport.readBytes(input, 1024));
    RecordedRequest recorded = server.takeRequest();
    assertNull(recorded.getHeader("Authorization"));
    assertTrue(recorded.getHeader("User-Agent").startsWith("dashscope-sdk-java/"));
    assertTrue(recorded.getHeader("x-dashscope-sdk-client").contains("sandbox3"));
  }

  @Test
  void streamBodyHasNoReadTimeout() throws Exception {
    server.enqueue(new MockResponse().setBody("late").setBodyDelay(1200, TimeUnit.MILLISECONDS));
    HttpTransport.Response<InputStream> response =
        http.sendStream(request("/sse", Duration.ofSeconds(5)));
    try (InputStream input = response.body()) {
      byte[] buffer = new byte[16];
      int count = input.read(buffer);
      assertEquals("late", new String(buffer, 0, count, StandardCharsets.UTF_8));
    }
  }

  @Test
  @ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
  @ClearEnvironmentVariable(key = "DASHSCOPE_WEBSOCKET_BASE_URL")
  @ClearSystemProperty(key = "dashscope.workspace")
  @ClearSystemProperty(key = "dashscope.ws.base.url")
  @SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
  void constructionDoesNotTriggerLegacyWsWarning() throws Exception {
    // The warn branch's observable side effect is the once-per-process flag; slf4j-simple caches
    // System.err, so capturing the log stream is not reliable here.
    Field flagField = ConfigResolver.class.getDeclaredField("LEGACY_WS_WARNED");
    flagField.setAccessible(true);
    AtomicBoolean warned = (AtomicBoolean) flagField.get(null);
    boolean previous = warned.get();
    warned.set(false);
    try {
      HttpTransport fresh = new HttpTransport();
      fresh.close();
      assertFalse(warned.get(), "HTTP-only sandbox must not trigger the legacy WS gateway warning");
    } finally {
      warned.set(previous);
    }
  }
}
