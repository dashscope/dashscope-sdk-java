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
import okhttp3.mockwebserver.RecordedRequest;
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
class RawPostMockTest {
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
  void successReturnsVerbatimBytesAndSendsRawBody() throws Exception {
    byte[] answer = "v=0\r\na=answer\r\n".getBytes(StandardCharsets.UTF_8);
    server.enqueue(new MockResponse().setResponseCode(200).setBody(new Buffer().write(answer)));
    try (HttpTransport t = transport(true)) {
      RawResponse raw =
          t.executePostRaw(
              "/webrtc/realtime?model=m1",
              "application/sdp",
              "v=0\r\na=offer\r\n",
              "audio",
              RequestOptions.NONE);
      assertEquals(200, raw.getStatusCode());
      assertArrayEquals(answer, raw.getBody());
      assertNull(raw.getErrorCode());
    }
    RecordedRequest request = server.takeRequest();
    assertEquals("POST", request.getMethod());
    assertEquals("/webrtc/realtime?model=m1", request.getPath());
    // OkHttp's String RequestBody appends the UTF-8 charset parameter; the media type stays sdp.
    assertEquals("application/sdp; charset=utf-8", request.getHeader("Content-Type"));
    assertEquals("v=0\r\na=offer\r\n", request.getBody().readUtf8());
  }

  @Test
  void errorRaisesWhenRaising() {
    server.enqueue(
        new MockResponse()
            .setResponseCode(400)
            .setBody("{\"error\":{\"code\":\"InvalidParameter\",\"message\":\"bad sdp\"}}"));
    try (HttpTransport t = transport(true)) {
      BadRequestException e =
          assertThrows(
              BadRequestException.class,
              () ->
                  t.executePostRaw(
                      "/webrtc/realtime", "application/sdp", "x", "audio", RequestOptions.NONE));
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
      RawResponse raw =
          t.executePostRaw(
              "/webrtc/realtime", "application/sdp", "x", "audio", RequestOptions.NONE);
      assertEquals(404, raw.getStatusCode());
      assertEquals("NotFound", raw.getErrorCode());
      assertEquals("gone", raw.getErrorMessage());
    }
  }

  @Test
  void codelessErrorBackfillsHttpCode() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(502).setBody("<html>bad gateway</html>"));
    try (HttpTransport t = transport(false)) {
      RawResponse raw =
          t.executePostRaw(
              "/webrtc/realtime", "application/sdp", "x", "audio", RequestOptions.NONE);
      assertEquals("HTTP_502", raw.getErrorCode());
    }
  }
}
