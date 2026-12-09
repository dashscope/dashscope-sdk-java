// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.transport;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.alibaba.dashscope.ClientOptions;
import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.config.ConfigResolver;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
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
class TransportAbsoluteUrlMockTest {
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
                    .maxRetries(0)
                    .build()));
  }

  @AfterEach
  void tearDown() throws IOException {
    transport.close();
    server.shutdown();
  }

  private void enqueueOk() {
    server.enqueue(
        new MockResponse().setResponseCode(200).setBody("{\"object\":\"list\",\"data\":[]}"));
  }

  @Test
  void absoluteGetUrlBypassesBaseUrl() throws Exception {
    enqueueOk();
    transport.executeGet(
        server.url("/compatible-mode/v1/files").toString(),
        (Map<String, String>) null,
        "batches2",
        RequestOptions.NONE);
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/compatible-mode/v1/files", request.getPath());
  }

  @Test
  void absoluteDeleteUrlBypassesBaseUrl() throws Exception {
    enqueueOk();
    transport.executeDelete(
        server.url("/compatible-mode/v1/files/f1").toString(), "batches2", RequestOptions.NONE);
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("DELETE", request.getMethod());
    assertEquals("/compatible-mode/v1/files/f1", request.getPath());
  }

  @Test
  void absoluteFormUrlBypassesBaseUrl() throws Exception {
    enqueueOk();
    transport.executeForm(
        server.url("/compatible-mode/v1/files").toString(),
        Collections.singletonMap("purpose", "batch"),
        "file",
        "a.jsonl",
        "{}\n".getBytes(StandardCharsets.UTF_8),
        "application/octet-stream",
        "batches2",
        RequestOptions.NONE);
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/compatible-mode/v1/files", request.getPath());
  }

  @Test
  void relativePathsStillUseBaseUrl() throws Exception {
    enqueueOk();
    transport.executeGet("/tasks", (Map<String, String>) null, "jobs", RequestOptions.NONE);
    assertEquals("/tasks", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }
}
