// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.transport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.ClientOptions;
import com.alibaba.dashscope.config.ConfigResolver;
import java.io.IOException;
import okhttp3.Call;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** newRawCall: the sandbox convergence escape hatch on the 3.0 core transport. */
class RawCallTest {
  private MockWebServer server;
  private HttpTransport transport;

  @BeforeEach
  void setUp() throws IOException {
    server = new MockWebServer();
    server.start();
    transport =
        new HttpTransport(
            ConfigResolver.resolve(
                ClientOptions.builder()
                    .apiKey("test-key")
                    .baseUrl(server.url("/").toString())
                    .build()));
  }

  @AfterEach
  void tearDown() throws IOException {
    transport.close();
    server.shutdown();
  }

  @Test
  void rawCallIsTaggedNoRetryAndCarriesNoAuth() throws Exception {
    server.enqueue(new MockResponse().setBody("{}"));
    Request request = new Request.Builder().url(server.url("/raw")).get().build();
    Call call = transport.newRawCall(request, false);
    assertNotNull(call.request().tag(RequestTags.NoRetry.class));
    try (Response response = call.execute()) {
      assertEquals(200, response.code());
    }
    RecordedRequest recorded = server.takeRequest();
    // No Auth tag -> AuthInterceptor must not attach the config API key.
    assertNull(recorded.getHeader("Authorization"));
    assertTrue(recorded.getHeader("User-Agent").startsWith("dashscope-sdk-java/"));
  }

  @Test
  void streamRawCallReadsBody() throws Exception {
    server.enqueue(new MockResponse().setBody("data"));
    Request request = new Request.Builder().url(server.url("/stream")).get().build();
    try (Response response = transport.newRawCall(request, true).execute()) {
      assertEquals("data", response.body().string());
    }
  }

  @Test
  void rawIoFailurePropagatesAsIOException() throws Exception {
    Request request = new Request.Builder().url(server.url("/gone")).get().build();
    Call call = transport.newRawCall(request, false);
    server.shutdown();
    // Raw exchange must not translate into the core unchecked error family.
    assertThrows(IOException.class, call::execute);
  }
}
