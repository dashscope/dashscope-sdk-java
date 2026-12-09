// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.types.models.ModelList;
import com.alibaba.dashscope.types.models.ModelsListParams;
import java.io.IOException;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

/** Catalog cache behavior: hits, refresh, error/bypass rules, credential isolation. */
@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class ModelsCacheMockTest {
  private MockWebServer server;
  private DashScopeClient client;

  @BeforeEach
  void setUp() throws IOException {
    server = new MockWebServer();
    server.start();
    client =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .build();
  }

  @AfterEach
  void tearDown() throws IOException {
    client.close();
    server.shutdown();
  }

  private static MockResponse okJson(String json) {
    return new MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody(json);
  }

  @Test
  void identicalReadsHitCache() throws Exception {
    server.enqueue(okJson("{\"output\":{\"models\":[{\"model\":\"a\"}],\"total\":1}}"));
    ModelList p1 = client.models().list(1, 10);
    ModelList p2 = client.models().list(1, 10);
    assertEquals(1, server.getRequestCount());
    assertNotSame(p1.getModels().get(0), p2.getModels().get(0)); // re-parsed fresh objects
  }

  @Test
  void getSharesCacheWithListProbeQuery() throws Exception {
    server.enqueue(okJson("{\"output\":{\"models\":[{\"model\":\"a\"}]}}"));
    client.models().get("a");
    assertTrue(client.models().isAvailable("a"));
    assertEquals(1, server.getRequestCount());
  }

  @Test
  void refreshSkipsLookupButUpdates() throws Exception {
    server.enqueue(okJson("{\"output\":{\"models\":[{\"model\":\"a\"}],\"total\":1}}"));
    server.enqueue(okJson("{\"output\":{\"models\":[{\"model\":\"b\"}],\"total\":1}}"));
    client.models().list(ModelsListParams.builder().build());
    ModelList refreshed =
        client.models().list(ModelsListParams.builder().build(), true, RequestOptions.NONE);
    assertEquals("b", refreshed.getModels().get(0).getModel());
    assertEquals(2, server.getRequestCount());
    ModelList cached = client.models().list(ModelsListParams.builder().build());
    assertEquals("b", cached.getModels().get(0).getModel()); // updated entry served
    assertEquals(2, server.getRequestCount());
  }

  @Test
  void errorsNeverCached() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(500)
            .setBody("{\"code\":\"InternalError\",\"message\":\"x\"}"));
    server.enqueue(okJson("{\"output\":{\"models\":[],\"total\":0}}"));
    try (DashScopeClient lenient =
        DashScopeClient.builder()
            .apiKey("k")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .raiseOnError(false)
            .build()) {
      lenient.models().list(1, 10); // error envelope, not cached
      lenient.models().list(1, 10); // must hit network again
      assertEquals(2, server.getRequestCount());
    }
  }

  @Test
  void extraHeadersBypassCache() throws Exception {
    server.enqueue(okJson("{\"output\":{\"models\":[],\"total\":0}}"));
    server.enqueue(okJson("{\"output\":{\"models\":[],\"total\":0}}"));
    RequestOptions opts = RequestOptions.builder().header("X-Trace", "1").build();
    client.models().list(ModelsListParams.builder().build(), opts);
    client.models().list(ModelsListParams.builder().build(), opts);
    assertEquals(2, server.getRequestCount());
  }

  @Test
  void injectedHttpClientBypassesCache() throws Exception {
    server.enqueue(okJson("{\"output\":{\"models\":[],\"total\":0}}"));
    server.enqueue(okJson("{\"output\":{\"models\":[],\"total\":0}}"));
    try (DashScopeClient injected =
        DashScopeClient.builder()
            .apiKey("k")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .httpClient(new okhttp3.OkHttpClient())
            .build()) {
      injected.models().list(1, 10);
      injected.models().list(1, 10);
      assertEquals(2, server.getRequestCount());
    }
  }

  @Test
  void differentCredentialsNeverShareEntries() throws Exception {
    server.enqueue(okJson("{\"output\":{\"models\":[{\"model\":\"a\"}],\"total\":1}}"));
    server.enqueue(okJson("{\"output\":{\"models\":[{\"model\":\"b\"}],\"total\":1}}"));
    client.models().list(1, 10);
    client.models().list(1, 10, null, RequestOptions.builder().apiKey("other-key").build());
    assertEquals(2, server.getRequestCount());
  }
}
