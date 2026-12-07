// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.config.ConfigResolver;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.transport.RequestTags;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.logging.HttpLoggingInterceptor;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

/**
 * NoLogging pin: sandbox URLs (presigned uploads, data-plane endpoints) carry credentials in the
 * query string, which header redaction cannot mask — tagged requests must never reach the network
 * log, even at BODY level.
 */
@SetEnvironmentVariable(key = "DASHSCOPE_NETWORK_LOGGING_LEVEL", value = "BODY")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class NoLoggingParityTest {
  private MockWebServer server;
  private final List<Logger> loggers = new ArrayList<>();
  private Handler handler;
  private final List<String> lines = Collections.synchronizedList(new ArrayList<>());

  @BeforeEach
  void setUp() throws IOException {
    server = new MockWebServer();
    server.start();
    handler =
        new Handler() {
          @Override
          public void publish(LogRecord record) {
            lines.add(record.getMessage());
          }

          @Override
          public void flush() {}

          @Override
          public void close() {}
        };
    // okhttp 3.x logs under the interceptor name; 4.x routes through Platform
    // ("okhttp3.OkHttpClient").
    for (String name :
        new String[] {"okhttp3.OkHttpClient", HttpLoggingInterceptor.class.getName()}) {
      Logger logger = Logger.getLogger(name);
      logger.addHandler(handler);
      logger.setUseParentHandlers(false);
      logger.setLevel(Level.ALL);
      loggers.add(logger);
    }
  }

  @AfterEach
  void tearDown() throws IOException {
    for (Logger logger : loggers) {
      logger.removeHandler(handler);
      logger.setUseParentHandlers(true);
      logger.setLevel(null);
    }
    loggers.clear();
    server.shutdown();
  }

  @Test
  void taggedRawRequestIsNeverLogged() throws Exception {
    HttpTransport transport =
        new HttpTransport(
            ConfigResolver.resolve(
                ClientOptions.builder()
                    .apiKey("test-key")
                    .baseUrl(server.url("/").toString())
                    .build()));
    server.enqueue(new MockResponse().setBody("{}"));
    Request request =
        new Request.Builder()
            .url(server.url("/tagged?Signature=secret"))
            .get()
            .tag(RequestTags.NoLogging.class, RequestTags.NoLogging.INSTANCE)
            .build();
    try (Response response = transport.newRawCall(request, false).execute()) {
      assertEquals(200, response.code());
    }
    transport.close();
    assertTrue(
        lines.stream().noneMatch(line -> line.contains("secret") || line.contains("/tagged")));
  }

  @Test
  void untaggedRawRequestIsStillLogged() throws Exception {
    HttpTransport transport =
        new HttpTransport(
            ConfigResolver.resolve(
                ClientOptions.builder()
                    .apiKey("test-key")
                    .baseUrl(server.url("/").toString())
                    .build()));
    server.enqueue(new MockResponse().setBody("{}"));
    Request request = new Request.Builder().url(server.url("/plain")).get().build();
    try (Response response = transport.newRawCall(request, false).execute()) {
      assertEquals(200, response.code());
    }
    transport.close();
    assertTrue(lines.stream().anyMatch(line -> line.contains("/plain")));
  }

  @Test
  void sandboxAdapterRequestsAreNeverLogged() throws Exception {
    server.enqueue(new MockResponse().setBody("{}"));
    try (com.alibaba.dashscope.applications.agentstudio.sandbox.internal.HttpTransport http =
        new com.alibaba.dashscope.applications.agentstudio.sandbox.internal.HttpTransport()) {
      http.send(
          new com.alibaba.dashscope.applications.agentstudio.sandbox.internal.HttpTransport.Request(
              server.url("/upload?Signature=secret").uri(), Duration.ofSeconds(5)),
          (status, input) ->
              com.alibaba.dashscope.applications.agentstudio.sandbox.internal.HttpTransport
                  .readBytes(input, 1024));
    }
    assertTrue(
        lines.stream().noneMatch(line -> line.contains("secret") || line.contains("/upload")));
  }
}
