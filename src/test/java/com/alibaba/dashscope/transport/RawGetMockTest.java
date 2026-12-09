// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.transport;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.alibaba.dashscope.ClientOptions;
import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.config.ConfigResolver;
import com.alibaba.dashscope.errors.BadRequestException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okio.Buffer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class RawGetMockTest {
  private MockWebServer server;

  @BeforeEach
  void setUp() throws IOException {
    server = new MockWebServer();
    server.start();
  }

  @AfterEach
  void tearDown() throws IOException {
    server.shutdown();
  }

  private HttpTransport transport(boolean raiseOnError) {
    return new HttpTransport(
        ConfigResolver.resolve(
            ClientOptions.builder()
                .apiKey("test-key")
                .baseUrl(server.url("/").toString())
                .maxRetries(0)
                .raiseOnError(raiseOnError)
                .build()));
  }

  @Test
  void successReturnsVerbatimBytesWithoutJsonParsing() throws Exception {
    byte[] jsonl = "{\"a\":1}\nnot-json-line\n".getBytes(StandardCharsets.UTF_8);
    server.enqueue(new MockResponse().setResponseCode(200).setBody(new Buffer().write(jsonl)));
    try (HttpTransport t = transport(true)) {
      RawResponse raw = t.executeGetRaw("/files/f1/content", "batches2", RequestOptions.NONE);
      assertEquals(200, raw.getStatusCode());
      assertArrayEquals(jsonl, raw.getBody());
      assertNull(raw.getErrorCode());
    }
  }

  @Test
  void errorRaisesWhenRaising() {
    server.enqueue(
        new MockResponse()
            .setResponseCode(400)
            .setBody("{\"error\":{\"code\":\"InvalidParameter\",\"message\":\"no such file\"}}"));
    try (HttpTransport t = transport(true)) {
      BadRequestException e =
          assertThrows(
              BadRequestException.class,
              () -> t.executeGetRaw("/files/f1/content", "batches2", RequestOptions.NONE));
      assertEquals("InvalidParameter", e.getCode());
    }
  }

  @Test
  void errorSurfacesWhenNotRaising() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(404)
            .setBody("{\"error\":{\"code\":\"NotFound\",\"message\":\"gone\"}}"));
    try (HttpTransport t = transport(false)) {
      RawResponse raw = t.executeGetRaw("/files/f1/content", "batches2", RequestOptions.NONE);
      assertEquals(404, raw.getStatusCode());
      assertEquals("NotFound", raw.getErrorCode());
      assertEquals("gone", raw.getErrorMessage());
      assertEquals(
          "{\"error\":{\"code\":\"NotFound\",\"message\":\"gone\"}}",
          new String(raw.getBody(), StandardCharsets.UTF_8));
    }
  }

  @Test
  void codelessErrorBackfillsHttpCode() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(502).setBody("<html>bad gateway</html>"));
    try (HttpTransport t = transport(false)) {
      RawResponse raw = t.executeGetRaw("/files/f1/content", "batches2", RequestOptions.NONE);
      assertEquals("HTTP_502", raw.getErrorCode());
    }
  }
}
