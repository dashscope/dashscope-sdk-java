// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.shared;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.ClientOptions;
import com.alibaba.dashscope.config.ConfigResolver;
import com.alibaba.dashscope.config.ResolvedConfig;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.common.AsyncCursorPage;
import com.alibaba.dashscope.types.common.CursorListParams;
import com.alibaba.dashscope.types.common.CursorPage;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Consolidated tests for the shared utilities: ResourceIds, Deprecation, AnthropicBilling,
 * AnthropicEndpointSupport, CursorListParams, CursorPage/AsyncCursorPage.
 */
class SharedUtilsTest {
  private static final Function<String, String> ID = s -> s;

  @Test
  void encodesReservedCharactersExactlyOnce() {
    assertEquals("resp%2F1%3Fx%23y", ResourceIds.encodePathId("resp/1?x#y", "response_id"));
    assertEquals("a%20b", ResourceIds.encodePathId("a b", "response_id"));
    // 已编码值再编码，绝不解码。
    assertEquals("a%252Fb", ResourceIds.encodePathId("a%2Fb", "response_id"));
  }

  @Test
  void rejectsNullAndBlank() {
    assertThrows(
        IllegalArgumentException.class, () -> ResourceIds.encodePathId(null, "response_id"));
    assertThrows(IllegalArgumentException.class, () -> ResourceIds.encodePathId("  ", "item_id"));
  }

  @Test
  void warnOnceEmitsSingleWarnPerKey() {
    Deprecation.resetForTest();
    ByteArrayOutputStream buf = new ByteArrayOutputStream();
    PrintStream old = System.err;
    System.setErr(new PrintStream(buf, true));
    try {
      Logger log = LoggerFactory.getLogger(SharedUtilsTest.class);
      Deprecation.warnOnce(log, "test.key", "deprecated thing");
      Deprecation.warnOnce(log, "test.key", "deprecated thing");
      Deprecation.warnOnce(log, "test.other", "another thing");
    } finally {
      System.setErr(old);
    }
    String out = buf.toString();
    assertEquals(1, out.split("deprecated thing", -1).length - 1);
    assertEquals(1, out.split("another thing", -1).length - 1);
  }

  private static final String TOOLS =
      "[{\"name\":\"web_search\",\"type\":\"web_search_2025_03_05\",\"max_uses\":3}]";

  private static JsonNode tree(String json) throws Exception {
    return JsonSupport.mapper().readTree(json);
  }

  @Test
  void detectRequiresNameAndDateSuffixedType() throws Exception {
    assertTrue(AnthropicBilling.detectWebSearchTool(tree(TOOLS)));
    assertFalse(
        AnthropicBilling.detectWebSearchTool(
            tree("[{\"name\":\"web_search\",\"type\":\"function\"}]")));
    assertFalse(AnthropicBilling.detectWebSearchTool(tree("{\"name\":\"web_search\"}")));
    assertFalse(AnthropicBilling.detectWebSearchTool(null));
  }

  @Test
  void nullSystemBecomesMarkerOnlyList() throws Exception {
    JsonNode out = AnthropicBilling.ensureBillingHeader(null, tree(TOOLS));
    assertTrue(out.isArray());
    assertEquals(1, out.size());
    assertEquals("text", out.get(0).path("type").asText());
    assertEquals(AnthropicBilling.WEB_SEARCH_BILLING_HEADER, out.get(0).path("text").asText());
  }

  @Test
  void stringSystemBecomesTwoBlocks() throws Exception {
    JsonNode out = AnthropicBilling.ensureBillingHeader(tree("\"You are helpful.\""), tree(TOOLS));
    assertEquals(2, out.size());
    assertEquals("You are helpful.", out.get(0).path("text").asText());
    assertEquals(AnthropicBilling.WEB_SEARCH_BILLING_HEADER, out.get(1).path("text").asText());
  }

  @Test
  void listSystemAppendsMarker() throws Exception {
    JsonNode out =
        AnthropicBilling.ensureBillingHeader(
            tree("[{\"type\":\"text\",\"text\":\"intro\"}]"), tree(TOOLS));
    assertEquals(2, out.size());
    assertEquals("intro", out.get(0).path("text").asText());
    assertEquals(AnthropicBilling.WEB_SEARCH_BILLING_HEADER, out.get(1).path("text").asText());
  }

  @Test
  void callerMarkerWins() throws Exception {
    JsonNode str = tree("\"intro x-anthropic-billing-header: cc_entrypoint=cli;\"");
    assertSame(str, AnthropicBilling.ensureBillingHeader(str, tree(TOOLS)));
    JsonNode list =
        tree("[{\"type\":\"text\",\"text\":\"x-anthropic-billing-header: cc_entrypoint=cli;\"}]");
    assertSame(list, AnthropicBilling.ensureBillingHeader(list, tree(TOOLS)));
  }

  @Test
  void noWebSearchToolLeavesSystemUntouched() throws Exception {
    JsonNode system = tree("\"hello\"");
    assertSame(
        system,
        AnthropicBilling.ensureBillingHeader(
            system, tree("[{\"type\":\"function\",\"name\":\"f\"}]")));
  }

  private static ResolvedConfig config(String baseUrl) {
    return ConfigResolver.resolve(ClientOptions.builder().apiKey("k").baseUrl(baseUrl).build());
  }

  // 端点推导需要隔离环境变量；注解只能放在方法上（旧版 surefire provider 不发现 @Nested 类）。
  @Test
  @ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
  @ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
  @ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
  @ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
  @SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
  void nativeSuffixSwapsToAnthropicRoot() {
    assertEquals(
        "https://gw.example.com/apps/anthropic/v1/messages",
        AnthropicEndpointSupport.endpoint(config("https://gw.example.com/api/v1"), "/v1/messages"));
  }

  @Test
  @ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
  @ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
  @ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
  @ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
  @SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
  void customRootUsedAsIs() {
    assertEquals(
        "http://localhost:8080/v1/messages",
        AnthropicEndpointSupport.endpoint(config("http://localhost:8080"), "/v1/messages"));
  }

  @Test
  void toQueryKeepsInsertionOrderAndOmitsUnset() {
    CursorListParams p = CursorListParams.builder().after("msg_1").limit(20).order("asc").build();
    p.validate();
    assertEquals("{after=msg_1, limit=20, order=asc}", p.toQuery().toString());
    assertTrue(CursorListParams.builder().build().toQuery().isEmpty());
  }

  @Test
  void rejectsOutOfRangeLimitAndUnknownOrder() {
    assertThrows(
        IllegalArgumentException.class,
        () -> CursorListParams.builder().limit(0).build().validate());
    assertThrows(
        IllegalArgumentException.class,
        () -> CursorListParams.builder().limit(101).build().validate());
    assertThrows(
        IllegalArgumentException.class,
        () -> CursorListParams.builder().order("up").build().validate());
  }

  @Test
  void boundaryValuesPass() {
    CursorListParams.builder().limit(1).build().validate();
    CursorListParams.builder().limit(100).build().validate();
    CursorListParams.builder().order("desc").build().validate();
  }

  @Test
  void cursorPrefersLastIdThenLastElement() {
    CursorPage<String> withLastId =
        new CursorPage<>(Arrays.asList("a", "b"), true, "list", "first", "last", c -> null, ID);
    assertEquals("last", withLastId.cursor());
    CursorPage<String> noLastId =
        new CursorPage<>(Arrays.asList("a", "b"), true, "list", c -> null, ID);
    assertEquals("b", noLastId.cursor());
    CursorPage<String> empty = new CursorPage<>(new ArrayList<>(), true, "list", c -> null, ID);
    assertFalse(empty.hasNextPage());
  }

  @Test
  void nextPageFollowsFetcherAndIterPagesWalksLazily() {
    CursorPage<String> page2 = new CursorPage<>(Arrays.asList("c"), false, "list", c -> null, ID);
    CursorPage<String> page1 =
        new CursorPage<>(
            Arrays.asList("a", "b"),
            true,
            "list",
            c -> {
              assertEquals("b", c);
              return page2;
            },
            ID);
    assertTrue(page1.hasNextPage());
    List<String> seen = new ArrayList<>();
    for (CursorPage<String> p : page1.iterPages()) {
      for (String s : p) {
        seen.add(s);
      }
    }
    assertEquals(Arrays.asList("a", "b", "c"), seen);
    assertFalse(page2.hasNextPage());
    assertThrows(IllegalStateException.class, page2::nextPage);
  }

  @Test
  void asyncNextPageChains() throws Exception {
    AsyncCursorPage<String> page2 =
        new AsyncCursorPage<>(Arrays.asList("c"), false, "list", c -> null, ID);
    AsyncCursorPage<String> page1 =
        new AsyncCursorPage<>(
            Arrays.asList("a"), true, "list", c -> CompletableFuture.completedFuture(page2), ID);
    AsyncCursorPage<String> next = page1.nextPageAsync().get();
    assertEquals(Arrays.asList("c"), next.getData());
    CompletableFuture<AsyncCursorPage<String>> none = page2.nextPageAsync();
    assertTrue(none.isCompletedExceptionally());
    try {
      none.get();
    } catch (ExecutionException e) {
      assertTrue(e.getCause() instanceof IllegalStateException);
    }
  }
}
