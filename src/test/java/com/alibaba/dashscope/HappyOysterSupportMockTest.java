// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.errors.ApiStatusException;
import com.alibaba.dashscope.types.happyoyster.AdventureWorldCreateParams;
import com.alibaba.dashscope.types.happyoyster.ImageRef;
import com.alibaba.dashscope.types.happyoyster.WorldCreateResult;
import java.io.IOException;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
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
class HappyOysterSupportMockTest {
  private static final String CREATE_OK =
      "{\"code\":0,\"message\":null,\"data\":{\"encryptedWorldId\":\"enc_1\","
          + "\"status\":\"generating\",\"firstFrame\":null}}";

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

  private DashScopeClient client(String baseUrl, boolean raiseOnError) {
    return DashScopeClient.builder()
        .apiKey("test-key")
        .baseUrl(baseUrl)
        .maxRetries(0)
        .raiseOnError(raiseOnError)
        .build();
  }

  private static AdventureWorldCreateParams params() {
    return AdventureWorldCreateParams.builder()
        .perspective("first_person")
        .prompt("a quiet valley")
        .firstFrameImage(ImageRef.builder().url("https://example.com/f.png").build())
        .build();
  }

  @Test
  void maasRootDerivationFromWorkspace() {
    // Pure local derivation assertion — no network: the derived maas host would resolve DNS.
    com.alibaba.dashscope.config.ResolvedConfig config =
        com.alibaba.dashscope.config.ConfigResolver.resolve(
            ClientOptions.builder().apiKey("test-key").workspace("ws-test").build());
    assertEquals(
        "https://ws-test.cn-beijing.maas.aliyuncs.com"
            + "/api/v2/apps/happyoyster-1.0-adventure/openapi/v1/worlds",
        com.alibaba.dashscope.resources.happyoyster.HappyOysterSupport.endpoint(
            config, "adventure", "/worlds"));
  }

  @Test
  void customBaseUrlIsServiceRoot() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody(CREATE_OK));
    try (DashScopeClient c = client(server.url("/").toString(), true)) {
      c.happyoyster().adventure().createWorld(params());
    }
    assertEquals(
        "/api/v2/apps/happyoyster-1.0-adventure/openapi/v1/worlds", server.takeRequest().getPath());
  }

  @Test
  void legacyGatewayWithoutWorkspaceThrows() {
    server.enqueue(new MockResponse().setResponseCode(200).setBody(CREATE_OK));
    try (DashScopeClient c = client("https://dashscope.aliyuncs.com/api/v1", true)) {
      IllegalArgumentException e =
          assertThrows(
              IllegalArgumentException.class,
              () -> c.happyoyster().adventure().createWorld(params()));
      assertTrue(e.getMessage().contains("workspace"));
    }
    assertEquals(0, server.getRequestCount());
  }

  @Test
  void businessErrorMapsNumericCode() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setHeader("x-request-id", "rid-403001")
            .setBody("{\"code\":403001,\"message\":\"world not found\",\"data\":null}"));
    try (DashScopeClient c = client(server.url("/").toString(), true)) {
      // Numeric codes are unknown to the Errors catalog: plain ApiStatusException, status 200
      // (ErrorsAndInfoTest.unknownCode precedent; spec §5 forbids catalog changes).
      ApiStatusException e =
          assertThrows(
              ApiStatusException.class, () -> c.happyoyster().adventure().createWorld(params()));
      assertSame(ApiStatusException.class, e.getClass());
      assertEquals("403001", e.getCode());
      assertEquals(200, e.getStatusCode().intValue());
      assertEquals("rid-403001", e.getRequestId());
    }
  }

  @Test
  void businessErrorSamplesMapByCode() throws Exception {
    int[] codes = {400000, 404000, 409000, 429001, 500000};
    try (DashScopeClient c = client(server.url("/").toString(), true)) {
      for (int code : codes) {
        server.enqueue(
            new MockResponse()
                .setResponseCode(200)
                .setBody("{\"code\":" + code + ",\"message\":\"m\",\"data\":null}"));
        ApiStatusException e =
            assertThrows(
                ApiStatusException.class, () -> c.happyoyster().adventure().createWorld(params()));
        assertSame(ApiStatusException.class, e.getClass());
        assertEquals(String.valueOf(code), e.getCode());
        assertEquals(200, e.getStatusCode().intValue());
      }
    }
  }

  @Test
  void successExtractsDataAndRequestId() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setHeader("x-request-id", "rid-ok")
            .setBody(CREATE_OK));
    try (DashScopeClient c = client(server.url("/").toString(), true)) {
      WorldCreateResult result = c.happyoyster().adventure().createWorld(params());
      assertEquals("enc_1", result.getEncryptedWorldId());
      assertEquals("generating", result.getStatus());
      assertNull(result.getFirstFrame());
      assertEquals("rid-ok", result.getRequestId());
      assertEquals(200, result.getStatusCode());
      assertNull(result.getCode());
    }
  }

  @Test
  void gatewayRaw401BackfillsHttpCode() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(401).setBody("Unauthorized"));
    try (DashScopeClient c = client(server.url("/").toString(), true)) {
      ApiStatusException e =
          assertThrows(
              ApiStatusException.class, () -> c.happyoyster().adventure().createWorld(params()));
      assertEquals("HTTP_401", e.getCode());
      assertEquals(401, e.getStatusCode().intValue());
    }
  }

  @Test
  void gatewayRaw401WithRaiseOnErrorFalseReturnsErrorEnvelope() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(401).setBody("Unauthorized"));
    try (DashScopeClient c = client(server.url("/").toString(), false)) {
      WorldCreateResult result = c.happyoyster().adventure().createWorld(params());
      assertTrue(result.isError());
      assertEquals("HTTP_401", result.getCode());
      assertEquals(401, result.getStatusCode());
      assertNull(result.getEncryptedWorldId());
    }
  }

  @Test
  void raiseOnErrorFalseReturnsErrorEnvelope() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setBody("{\"code\":429001,\"message\":\"concurrency full\",\"data\":null}"));
    try (DashScopeClient c = client(server.url("/").toString(), false)) {
      WorldCreateResult result = c.happyoyster().adventure().createWorld(params());
      assertTrue(result.isError());
      assertEquals("429001", result.getCode());
      assertEquals("concurrency full", result.getMessage());
      assertEquals(200, result.getStatusCode());
      assertNull(result.getEncryptedWorldId());
    }
  }

  @Test
  void missingDataOnSuccessIsShapeFailure() throws Exception {
    server.enqueue(
        new MockResponse().setResponseCode(200).setBody("{\"code\":0,\"message\":null}"));
    try (DashScopeClient c = client(server.url("/").toString(), true)) {
      ApiStatusException e =
          assertThrows(
              ApiStatusException.class, () -> c.happyoyster().adventure().createWorld(params()));
      assertNull(e.getStatusCode());
    }
  }

  @Test
  void nonEnvelopeBodyIsShapeFailure() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody("{\"foo\":1}"));
    try (DashScopeClient c = client(server.url("/").toString(), true)) {
      assertThrows(
          ApiStatusException.class, () -> c.happyoyster().adventure().createWorld(params()));
    }
  }
}
