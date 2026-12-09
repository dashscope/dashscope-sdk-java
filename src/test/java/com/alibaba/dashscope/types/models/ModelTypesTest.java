// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.models;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.transport.JsonSupport;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Rich metadata parsing (price string fidelity, lenient unknowns) and filter-params builder. */
class ModelTypesTest {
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
}
