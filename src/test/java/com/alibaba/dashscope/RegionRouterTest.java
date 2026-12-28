// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

/** A5 explicit cross-region discovery: opt-in gate, key/region binding, error-tolerant probes. */
@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class RegionRouterTest {
  private MockWebServer bj;
  private MockWebServer sg;
  private DashScopeClient bjClient;
  private DashScopeClient sgClient;

  @BeforeEach
  void setUp() throws IOException {
    bj = new MockWebServer();
    bj.start();
    sg = new MockWebServer();
    sg.start();
    bjClient =
        DashScopeClient.builder()
            .apiKey("k")
            .region("cn-beijing")
            .baseUrl(bj.url("/").toString())
            .maxRetries(0)
            .build();
    sgClient =
        DashScopeClient.builder()
            .apiKey("k")
            .region("ap-southeast-1")
            .baseUrl(sg.url("/").toString())
            .maxRetries(0)
            .build();
  }

  @AfterEach
  void tearDown() throws IOException {
    bjClient.close();
    sgClient.close();
    bj.shutdown();
    sg.shutdown();
  }

  private Map<String, DashScopeClient> clients() {
    Map<String, DashScopeClient> map = new LinkedHashMap<>();
    map.put("cn-beijing", bjClient);
    map.put("ap-southeast-1", sgClient);
    return map;
  }

  private static MockResponse okJson(String json) {
    return new MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody(json);
  }

  @Test
  void optInRequired() {
    IllegalArgumentException e =
        assertThrows(IllegalArgumentException.class, () -> new RegionRouter(clients(), false));
    assertTrue(e.getMessage().contains("allowCrossRegion"));
    assertThrows(
        IllegalArgumentException.class, () -> new AsyncRegionRouter(Collections.emptyMap(), false));
  }

  @Test
  void emptyClientsRejected() {
    assertThrows(
        IllegalArgumentException.class, () -> new RegionRouter(Collections.emptyMap(), true));
  }

  @Test
  void keyMustMatchClientOwnRegion() {
    Map<String, DashScopeClient> mismatched = new LinkedHashMap<>();
    mismatched.put("ap-southeast-1", bjClient); // bjClient.config.region == cn-beijing
    IllegalArgumentException e =
        assertThrows(IllegalArgumentException.class, () -> new RegionRouter(mismatched, true));
    assertTrue(e.getMessage().contains("cn-beijing"));
    Map<String, DashScopeClient> unsafe = new LinkedHashMap<>();
    unsafe.put("Bad_Region", bjClient);
    assertThrows(IllegalArgumentException.class, () -> new RegionRouter(unsafe, true));
  }

  @Test
  void aggregatesAvailabilityAndRecordsErrorsWithoutAbort() throws Exception {
    bj.enqueue(okJson("{\"output\":{\"models\":[{\"model\":\"qwen-plus\"}]}}"));
    sg.enqueue(
        new MockResponse()
            .setResponseCode(500)
            .setBody("{\"code\":\"InternalError\",\"message\":\"boom\"}"));
    RegionRouter router = new RegionRouter(clients(), true);
    ModelAvailability avail = router.models().availableRegions("qwen-plus");
    assertEquals("qwen-plus", avail.getModel());
    assertEquals(Collections.singletonList("cn-beijing"), avail.availableIn());
    RegionModelInfo ok = avail.getRegions().get("cn-beijing");
    assertTrue(ok.isAvailable());
    assertEquals("qwen-plus", ok.getModel().getModel());
    assertEquals("cn-beijing", ok.getModel().getServedRegion());
    assertNull(ok.getError());
    RegionModelInfo failed = avail.getRegions().get("ap-southeast-1");
    assertFalse(failed.isAvailable());
    assertNull(failed.getModel());
    assertEquals("InternalError: boom", failed.getError());
  }

  @Test
  void discoversRegionFromBareArrayCatalog() {
    bj.enqueue(okJson("{\"output\":[{\"model\":\"qwen-plus\"}]}"));
    sg.enqueue(okJson("{\"data\":[]}"));
    ModelAvailability availability =
        new RegionRouter(clients(), true).models().availableRegions("qwen-plus");
    assertEquals(Collections.singletonList("cn-beijing"), availability.availableIn());
  }

  @Test
  void blankModelRejected() {
    RegionRouter router = new RegionRouter(clients(), true);
    assertThrows(IllegalArgumentException.class, () -> router.models().availableRegions(" "));
  }

  @Test
  void reusesCatalogCacheOneReadPerRegion() throws Exception {
    bj.enqueue(okJson("{\"output\":{\"models\":[{\"model\":\"qwen-plus\"}]}}"));
    sg.enqueue(okJson("{\"output\":{\"models\":[]}}"));
    RegionRouter router = new RegionRouter(clients(), true);
    router.models().availableRegions("qwen-plus");
    router.models().availableRegions("qwen-plus");
    assertEquals(1, bj.getRequestCount());
    assertEquals(1, sg.getRequestCount());
    bj.enqueue(okJson("{\"output\":{\"models\":[{\"model\":\"qwen-plus\"}]}}"));
    sg.enqueue(okJson("{\"output\":{\"models\":[]}}"));
    router.models().availableRegions("qwen-plus", null, true); // refresh 穿透
    assertEquals(2, bj.getRequestCount());
    assertEquals(2, sg.getRequestCount());
  }

  @Test
  void asyncRouterMirrorsSync() throws Exception {
    try (DashScopeAsyncClient abj =
            DashScopeAsyncClient.builder()
                .apiKey("k")
                .region("cn-beijing")
                .baseUrl(bj.url("/").toString())
                .maxRetries(0)
                .build();
        DashScopeAsyncClient asg =
            DashScopeAsyncClient.builder()
                .apiKey("k")
                .region("ap-southeast-1")
                .baseUrl(sg.url("/").toString())
                .maxRetries(0)
                .build()) {
      bj.enqueue(okJson("{\"output\":{\"models\":[{\"model\":\"qwen-plus\"}]}}"));
      sg.enqueue(okJson("{\"output\":{\"models\":[]}}"));
      Map<String, DashScopeAsyncClient> map = new LinkedHashMap<>();
      map.put("cn-beijing", abj);
      map.put("ap-southeast-1", asg);
      AsyncRegionRouter router = new AsyncRegionRouter(map, true);
      ModelAvailability avail =
          router.models().availableRegions("qwen-plus").get(5, TimeUnit.SECONDS);
      assertEquals(Collections.singletonList("cn-beijing"), avail.availableIn());
      assertFalse(avail.getRegions().get("ap-southeast-1").isAvailable());
      assertNull(avail.getRegions().get("ap-southeast-1").getError()); // 空目录 ≠ 错误
    }
  }
}
