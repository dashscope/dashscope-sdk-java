// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.transport;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.alibaba.dashscope.ClientOptions;
import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.config.ConfigResolver;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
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

/** Multi-value query support: repeated keys go out in insertion order (array filters). */
@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class HttpTransportMultiQueryTest {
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

  @Test
  void repeatedKeysGoOutInOrder() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody("{}"));
    QueryParams query =
        QueryParams.create()
            .add("page_no", "1")
            .add("capabilities", Arrays.asList("TG", "Reasoning"))
            .add("page_size", "10");
    transport.executeGetWithQueryParams("/models", query, "models", RequestOptions.NONE);
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals(
        "/models?page_no=1&capabilities=TG&capabilities=Reasoning&page_size=10", request.getPath());
  }

  @Test
  void singleValueMapOverloadUnchanged() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody("{}"));
    Map<String, String> query = new LinkedHashMap<>();
    query.put("page_no", "2");
    query.put("page_size", "5");
    transport.executeGet("/models", query, "models", RequestOptions.NONE);
    assertEquals(
        "/models?page_no=2&page_size=5", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void asMapPreservesValueOrder() {
    QueryParams query =
        QueryParams.create().add("providers", Arrays.asList("b", "a")).add("name", "x");
    assertEquals(Arrays.asList("b", "a"), query.asMap().get("providers"));
    assertEquals(Collections.singletonList("x"), query.asMap().get("name"));
  }
}
