// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.alibaba.dashscope.applications.agentstudio.sandbox.internal.HttpTransport;
import java.io.IOException;
import java.time.Duration;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.Test;

/** Verify the single-exchange policy on the dedicated Sandbox wire client, not just its tags. */
class SandboxRawCallTest {
  @Test
  void retryAfterZeroNeverReplaysPost() throws Exception {
    try (MockWebServer server = new MockWebServer();
        HttpTransport http = new HttpTransport()) {
      server.start();
      server.enqueue(new MockResponse().setResponseCode(503).setHeader("Retry-After", "0"));
      server.enqueue(new MockResponse().setResponseCode(200));
      HttpTransport.Request request =
          new HttpTransport.Request(server.url("/mutate").uri(), Duration.ofSeconds(3))
              .method("POST", HttpTransport.bytes(new byte[] {42}));
      HttpTransport.Response<byte[]> response =
          http.send(request, (status, input) -> HttpTransport.readBytes(input, 1024));
      assertEquals(503, response.statusCode());
      assertEquals("0", response.header("Retry-After"));
      assertEquals(1, server.getRequestCount());
      RecordedRequest observed = server.takeRequest();
      assertEquals("POST", observed.getMethod());
      assertNull(observed.getHeader("Authorization"));
    }
  }

  @Test
  void networkFailureRemainsAnIOException() throws Exception {
    MockWebServer server = new MockWebServer();
    server.start();
    HttpTransport.Request request =
        new HttpTransport.Request(server.url("/gone").uri(), Duration.ofSeconds(3));
    server.shutdown();
    try (HttpTransport http = new HttpTransport()) {
      assertThrows(IOException.class, () -> http.send(request, (status, input) -> status));
    }
  }
}
