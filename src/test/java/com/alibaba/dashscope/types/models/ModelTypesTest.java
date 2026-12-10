// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.models;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.transport.JsonSupport;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import org.junit.jupiter.api.Test;

/**
 * Rich metadata parsing (price string fidelity, lenient unknowns), filter-params builder and the
 * offset traversal contract (requested-cursor advance, totalUnknown full-page continuation).
 */
class ModelTypesTest {
  private static ModelList page(int no, int size, int total, int items) {
    List<Model> models = new ArrayList<>();
    for (int i = 0; i < items; i++) {
      models.add(
          JsonSupport.mapper()
              .convertValue(Collections.singletonMap("model", "m" + no + "-" + i), Model.class));
    }
    return new ModelList(no, size, total, models);
  }

  @Test
  void richMetadataParsesWithPriceStringFidelity() throws Exception {
    String json =
        "{\"model\":\"qwen-max\",\"name\":\"Qwen-Max\",\"description\":\"flagship\","
            + "\"capabilities\":[\"TG\",\"Reasoning\"],\"inference_provider\":\"bailian\","
            + "\"features\":[\"function-call\"],\"published_time\":\"2026-01-01\","
            + "\"equivalent_snapshot\":\"qwen-max-2026-01-01\","
            + "\"prices\":[{\"range_name\":\"Default\",\"prices\":["
            + "{\"type\":\"input\",\"price\":\"0.0008\",\"price_unit\":\"元/千token\",\"price_name\":\"输入\"}]}],"
            + "\"inference_metadata\":{\"request_modality\":[\"Text\"],\"response_modality\":[\"Text\"]},"
            + "\"model_info\":{\"context_window\":131072,\"max_input_tokens\":129024},"
            + "\"opensource\":false,\"unknown_future_field\":{\"x\":1}}";
    Model m = JsonSupport.mapper().readValue(json, Model.class);
    assertEquals("Qwen-Max", m.getName());
    assertEquals(Arrays.asList("TG", "Reasoning"), m.getCapabilities());
    assertEquals("0.0008", m.getPrices().get(0).getPrices().get(0).getPrice());
    assertEquals("Default", m.getPrices().get(0).getRangeName());
    assertEquals(Integer.valueOf(131072), m.getModelInfo().getContextWindow());
    assertNull(m.getModelInfo().getMaxOutputTokens());
    assertEquals(Collections.singletonList("Text"), m.getInferenceMetadata().getRequestModality());
    assertEquals(Boolean.FALSE, m.getOpenSource());
  }

  @Test
  void openSourceCamelAliasAccepted() throws Exception {
    Model m = JsonSupport.mapper().readValue("{\"open_source\":true}", Model.class);
    assertEquals(Boolean.TRUE, m.getOpenSource());
  }

  @Test
  void absentListsDefaultEmpty() throws Exception {
    Model m = JsonSupport.mapper().readValue("{}", Model.class);
    assertTrue(m.getCapabilities().isEmpty());
    assertTrue(m.getPrices().isEmpty());
    assertNull(m.getModelInfo());
  }

  @Test
  void paramsBuilderKeepsUnsetNullAndCopiesLists() {
    List<String> caps = new ArrayList<>(Collections.singletonList("TG"));
    ModelsListParams p = ModelsListParams.builder().capabilities(caps).provider("Bailian").build();
    caps.add("Reasoning");
    assertEquals(Collections.singletonList("TG"), p.getCapabilities());
    assertNull(p.getPageNo());
    assertNull(p.getProviders());
    assertEquals("Bailian", p.getProvider());
    assertEquals(Collections.singletonList("TG"), p.toBuilder().build().getCapabilities());
  }

  @Test
  void offsetArithmeticFromRequestedCursor() {
    // echo page_no drifts to 1; traversal must advance from the requested offsets
    ModelList p = page(1, 10, 25, 10).bindPagination((no, size) -> page(no, size, 25, 10), 2, 10);
    assertTrue(p.hasNextPage());
    ModelList next = p.nextPage();
    assertEquals(3, next.getPageNo());
  }

  @Test
  void totalUnknownContinuesWhileFull() {
    ModelList p = page(1, 2, 2, 2).markTotalUnknown();
    assertTrue(p.isTotalUnknown());
    assertTrue(p.hasNextPage()); // full page => keep walking even though total==items
    ModelList shortPage = page(2, 2, 1, 1).markTotalUnknown();
    assertFalse(shortPage.hasNextPage());
  }

  @Test
  void iterPagesWalksToExhaustion() {
    ModelList p1 = page(1, 2, 3, 2);
    ModelList p2 = page(2, 2, 3, 1);
    p1.bindPagination((no, size) -> no == 2 ? p2 : null, 1, 2);
    List<Integer> sizes = new ArrayList<>();
    for (ModelList p : p1.iterPages()) {
      sizes.add(p.getModels().size());
    }
    assertEquals(Arrays.asList(2, 1), sizes);
  }

  @Test
  void unboundPageCannotAdvance() {
    ModelList p = page(1, 10, 100, 10);
    assertTrue(p.hasNextPage());
    assertNull(p.nextPage());
  }

  @Test
  void asyncBoundPageRefusesSyncTraversal() {
    ModelList p =
        page(1, 2, 4, 2)
            .bindAsyncPagination(
                (no, size) -> CompletableFuture.completedFuture(page(no, size, 4, 2)), 1, 2);
    IllegalStateException e = assertThrows(IllegalStateException.class, p::nextPage);
    assertTrue(e.getMessage().contains("DashScopeAsyncClient"));
    assertEquals(2, p.nextPageAsync().join().getPageNo());
  }

  @Test
  void asyncWalkOfSyncBoundPagesDoesNotGrowStack() throws Exception {
    // Sync-bound pages advance through already-completed futures: the walk must loop,
    // not recurse, or a deep catalog (thousands of pages) overflows the stack and the
    // returned future never completes.
    int total = 20_000;
    @SuppressWarnings("unchecked")
    BiFunction<Integer, Integer, ModelList>[] fetch = new BiFunction[1];
    fetch[0] =
        (no, size) ->
            no <= total ? page(no, size, total, 1).bindPagination(fetch[0], no, size) : null;
    ModelList first = page(1, 1, total, 1).bindPagination(fetch[0], 1, 1);
    AtomicInteger seen = new AtomicInteger();
    first.iterPagesAsync(p -> seen.incrementAndGet()).get(10, TimeUnit.SECONDS);
    assertEquals(total, seen.get());
  }

  @Test
  void iteratorCoversCurrentPageOnly() {
    ModelList p = page(1, 2, 10, 2).bindPagination((no, size) -> page(no, size, 10, 2), 1, 2);
    int n = 0;
    for (Model ignored : p) {
      n++;
    }
    assertEquals(2, n);
  }
}
