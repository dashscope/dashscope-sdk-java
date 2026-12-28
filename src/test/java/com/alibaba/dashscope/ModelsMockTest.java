// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.errors.NotFoundException;
import com.alibaba.dashscope.types.models.Model;
import com.alibaba.dashscope.types.models.ModelList;
import com.alibaba.dashscope.types.models.ModelsListParams;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

/** MockWebServer tests for {@code models()} (Python v2 models.py parity), sync and async. */
@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class ModelsMockTest {
  private MockWebServer server;
  private DashScopeClient client;
  private DashScopeAsyncClient asyncClient;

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
    asyncClient =
        DashScopeAsyncClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .build();
  }

  @AfterEach
  void tearDown() throws IOException {
    client.close();
    asyncClient.close();
    server.shutdown();
  }

  private static MockResponse okJson(String json) {
    return new MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody(json);
  }

  @Test
  void legacyProviderOverloadFiltersServerSide() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"models\":[{\"model\":\"llama3\",\"source\":\"ModelScope\"}],"
                + "\"page_no\":1,\"page_size\":10,\"total\":1},\"request_id\":\"r1\"}"));
    ModelList page = client.models().list(1, 10, "modelscope", RequestOptions.NONE);
    assertEquals(1, page.getModels().size());
    assertEquals(1, page.getTotalCount()); // filtered total, not pre-filter
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/models?page_no=1&page_size=10&providers=modelscope", request.getPath());
  }

  @Test
  void listParamsSendRepeatedKeysAndScalars() throws Exception {
    server.enqueue(
        okJson("{\"output\":{\"models\":[],\"page_no\":1,\"page_size\":10,\"total\":0}}"));
    client
        .models()
        .list(
            ModelsListParams.builder()
                .pageNo(2)
                .pageSize(5)
                .name("qwen")
                .language("zh")
                .contextWindow(131072)
                .serviceSite("asia-pacific")
                .provider("Bailian")
                .providers(Arrays.asList("Bailian", "ModelScope"))
                .capabilities(Arrays.asList("TG", "Reasoning"))
                .features(Collections.singletonList("function-call"))
                .inferenceProviders(Collections.singletonList("bailian"))
                .supports(Collections.singletonList("stream"))
                .deploymentMethods(Collections.singletonList("mu"))
                .deploymentPtuServiceTiers(Collections.singletonList("basic"))
                .build());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals(
        "/models?page_no=2&page_size=5&providers=Bailian&providers=ModelScope"
            + "&name=qwen&language=zh&context_window=131072&service_site=asia-pacific"
            + "&inference_providers=bailian&capabilities=TG&capabilities=Reasoning"
            + "&features=function-call&supports=stream&deployment_methods=mu"
            + "&deployment_ptu_service_tiers=basic",
        request.getPath());
  }

  @Test
  void providerFoldsWithoutDuplicate() throws Exception {
    server.enqueue(okJson("{\"output\":{\"models\":[]}}"));
    client
        .models()
        .list(
            ModelsListParams.builder()
                .provider("Bailian")
                .providers(Collections.singletonList("Bailian"))
                .build());
    assertEquals(
        "/models?page_no=1&page_size=10&providers=Bailian",
        server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void listInjectsQueryContext() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"models\":[{\"model\":\"qwen-max\",\"served_region\":\"gateway-echo\","
                + "\"service_site\":\"wire-site\"}],\"total\":1}}"));
    try (DashScopeClient scoped =
        DashScopeClient.builder()
            .apiKey("k")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .region("ap-southeast-1")
            .workspace("ws-1")
            .build()) {
      ModelList page =
          scoped.models().list(ModelsListParams.builder().serviceSite("query-site").build());
      Model m = page.getModels().get(0);
      assertEquals("ap-southeast-1", m.getServedRegion()); // SDK value wins over echo
      assertEquals("ws-1", m.getWorkspace());
      assertEquals("wire-site", m.getServiceSite()); // wire value wins over filter echo
    }
  }

  @Test
  void serviceSiteEchoedWhenWireAbsent() throws Exception {
    server.enqueue(okJson("{\"output\":{\"models\":[{\"model\":\"m\"}],\"total\":1}}"));
    ModelList page =
        client.models().list(ModelsListParams.builder().serviceSite("query-site").build());
    assertEquals("query-site", page.getModels().get(0).getServiceSite());
  }

  @Test
  void nonArrayModelsReadsEmptyPage() throws Exception {
    server.enqueue(okJson("{\"output\":{\"models\":\"drifted\",\"total\":7}}"));
    ModelList page = client.models().list(1, 10);
    assertTrue(page.getModels().isEmpty());
  }

  @Test
  void bareArrayBodyReadsAsOnePage() throws Exception {
    server.enqueue(okJson("{\"output\":[{\"model\":\"a\"},{\"model\":\"b\"}]}"));
    ModelList page = client.models().list(1, 10);
    assertEquals(2, page.getModels().size());
    assertEquals(2, page.getTotalCount());
  }

  @Test
  void availabilityAcceptsBareOutputArray() {
    server.enqueue(okJson("{\"output\":[{\"model\":\"qwen-max\"}]}"));
    assertTrue(client.models().isAvailable("qwen-max"));
  }

  @Test
  void getAcceptsBareDataArray() {
    server.enqueue(okJson("{\"data\":[{\"model\":\"qwen-max\"}],\"request_id\":\"array-lookup\"}"));
    Model model = client.models().get("qwen-max");
    assertEquals("qwen-max", model.getModel());
    assertEquals("array-lookup", model.getRequestId());
  }

  @Test
  void nonObjectModelElementsSkipped() throws Exception {
    // Same leniency as the meta sub-resources: only object elements become models.
    server.enqueue(okJson("{\"output\":{\"models\":[\"x\",null,{\"model\":\"a\"}],\"total\":1}}"));
    ModelList page = client.models().list(1, 10);
    assertEquals(1, page.getModels().size());
    assertEquals("a", page.getModels().get(0).getModel());
  }

  @Test
  void missingTotalMarksTotalUnknown() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"models\":[{\"model\":\"a\"},{\"model\":\"b\"}],"
                + "\"page_no\":1,\"page_size\":2}}"));
    ModelList page = client.models().list(ModelsListParams.builder().pageSize(2).build());
    assertEquals(2, page.getTotalCount());
    assertTrue(page.isTotalUnknown());
    assertTrue(page.hasNextPage()); // full page continues instead of stopping at page 1
  }

  @Test
  void getRejectsBlankModel() {
    assertThrows(IllegalArgumentException.class, () -> client.models().get("  "));
    assertThrows(IllegalArgumentException.class, () -> client.models().get(null));
  }

  @Test
  void getReturnsFirstMatch() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"models\":[{\"model\":\"qwen-max\",\"provider\":\"Alibaba\"}]},"
                + "\"request_id\":\"r2\"}"));
    Model model = client.models().get("qwen-max");
    assertEquals("qwen-max", model.getModel());
    assertEquals("Alibaba", model.getProvider());
    assertEquals("r2", model.getRequestId());
    assertEquals("cn-beijing", model.getServedRegion());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/models?model=qwen-max&page_no=1&page_size=1", request.getPath());
  }

  @Test
  void getMissingRaisesNotFound() throws Exception {
    server.enqueue(okJson("{\"output\":{\"models\":[]},\"request_id\":\"r3\"}"));
    NotFoundException e =
        assertThrows(NotFoundException.class, () -> client.models().get("no-such-model"));
    assertTrue(e.getMessage().contains("no-such-model"));
    // Business-code layer: status pinned to 200.
    assertEquals(200, e.getStatusCode().intValue());
    assertEquals("r3", e.getRequestId());
  }

  @Test
  void nullOptionsFallBackToClientConfig() throws Exception {
    // v3.0 callers may pass null options; the transport normalizes null -> NONE, so the
    // models paths must tolerate it too and stamp the client-config workspace.
    try (DashScopeClient scoped =
        DashScopeClient.builder()
            .apiKey("k")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .workspace("ws-1")
            .build()) {
      server.enqueue(okJson("{\"output\":{\"models\":[{\"model\":\"qwen-max\"}],\"total\":1}}"));
      ModelList page = scoped.models().list(1, 10, null, null);
      assertEquals("ws-1", page.getModels().get(0).getWorkspace());
      server.enqueue(okJson("{\"output\":{\"models\":[{\"model\":\"qwen-max\"}]}}"));
      assertEquals("ws-1", scoped.models().get("qwen-max", null).getWorkspace());
      // Same probe query hits the catalog cache; no extra HTTP round trip.
      assertTrue(scoped.models().isAvailable("qwen-max", null));
      assertEquals(2, server.getRequestCount());
    }
  }

  @Test
  void nullParamsFallBackToDefaults() throws Exception {
    // Every sibling list service normalizes null params to builder defaults; models must too.
    server.enqueue(okJson("{\"output\":{\"models\":[{\"model\":\"qwen-max\"}],\"total\":1}}"));
    ModelList page = client.models().list(null);
    assertEquals("qwen-max", page.getModels().get(0).getModel());
    assertEquals(
        "/models?page_no=1&page_size=10", server.takeRequest(5, TimeUnit.SECONDS).getPath());
    server.enqueue(okJson("{\"output\":{\"models\":[{\"model\":\"qwen-max\"}],\"total\":1}}"));
    assertTrue(client.models().iter(null).hasNext());
  }

  @Test
  void getMissingWithRaiseOnErrorFalseReturnsEmptyModel() throws Exception {
    server.enqueue(okJson("{\"output\":{\"models\":[]},\"request_id\":\"r4\"}"));
    try (DashScopeClient lenient =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .raiseOnError(false)
            .build()) {
      Model model = lenient.models().get("no-such-model");
      assertNull(model.getModel());
      assertFalse(model.isError());
      assertEquals("r4", model.getRequestId());
      assertEquals("cn-beijing", model.getServedRegion());
    }
  }

  @Test
  void asyncListAllAndIsAvailable() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"models\":[{\"model\":\"a\"}],"
                + "\"page_no\":1,\"page_size\":100,\"total\":1}}"));
    assertEquals(
        1,
        asyncClient
            .models()
            .listAll(ModelsListParams.builder().build())
            .get(5, TimeUnit.SECONDS)
            .size());
    server.enqueue(okJson("{\"output\":{\"models\":[{\"model\":\"a\"}]}}"));
    assertTrue(asyncClient.models().isAvailable("a").get(5, TimeUnit.SECONDS));
  }

  @Test
  void asyncPageBindsAsyncTraversal() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"models\":[{\"model\":\"a\"}],"
                + "\"page_no\":1,\"page_size\":1,\"total\":2}}"));
    ModelList page =
        asyncClient
            .models()
            .list(ModelsListParams.builder().pageSize(1).build())
            .get(5, TimeUnit.SECONDS);
    assertThrows(IllegalStateException.class, page::nextPage);
    server.enqueue(
        okJson(
            "{\"output\":{\"models\":[{\"model\":\"b\"}],"
                + "\"page_no\":2,\"page_size\":1,\"total\":2}}"));
    assertEquals("b", page.nextPageAsync().get(5, TimeUnit.SECONDS).getModels().get(0).getModel());
  }

  @Test
  void asyncLegacyListBindsAsyncTraversal() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"models\":[{\"model\":\"a\"}],"
                + "\"page_no\":1,\"page_size\":1,\"total\":2}}"));
    ModelList page = asyncClient.models().list(1, 1).get(5, TimeUnit.SECONDS);
    assertThrows(IllegalStateException.class, page::nextPage);
    server.enqueue(
        okJson(
            "{\"output\":{\"models\":[{\"model\":\"b\"}],"
                + "\"page_no\":2,\"page_size\":1,\"total\":2}}"));
    assertEquals("b", page.nextPageAsync().get(5, TimeUnit.SECONDS).getModels().get(0).getModel());
  }

  @Test
  void asyncNullOptionsTolerated() throws Exception {
    // The async surface delegates to the sync service; null options must not NPE there.
    server.enqueue(okJson("{\"output\":{\"models\":[{\"model\":\"a\"}]}}"));
    assertEquals("a", asyncClient.models().get("a", null).get(5, TimeUnit.SECONDS).getModel());
  }

  @Test
  void asyncNullParamsTolerated() throws Exception {
    // Null params must normalize like the sync service, and any failure must surface through
    // the future, not as a synchronous throw at call time.
    server.enqueue(okJson("{\"output\":{\"models\":[{\"model\":\"a\"}]}}"));
    assertEquals(
        "a",
        asyncClient.models().list(null).get(5, TimeUnit.SECONDS).getModels().get(0).getModel());
  }

  @Test
  void asyncIterStreamsAllPages() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"models\":[{\"model\":\"a\"}],"
                + "\"page_no\":1,\"page_size\":1,\"total\":2}}"));
    server.enqueue(
        okJson(
            "{\"output\":{\"models\":[{\"model\":\"b\"}],"
                + "\"page_no\":2,\"page_size\":1,\"total\":2}}"));
    List<String> ids =
        asyncClient
            .models()
            .iter(ModelsListParams.builder().pageSize(1).build())
            .map(Model::getModel)
            .toList()
            .blockingGet();
    assertEquals(Arrays.asList("a", "b"), ids);
  }
}
