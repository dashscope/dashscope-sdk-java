// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.messages;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.transport.JsonSupport;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;

class MessagesTypesTest {
  @Test
  void messageParsesBlocksAndText() throws Exception {
    String wire =
        "{\"id\":\"msg_1\",\"type\":\"message\",\"role\":\"assistant\",\"model\":\"qwen-plus\",\"content\":[{\"type\":\"thinking\",\"thinking\":\"let"
            + " me think\",\"signature\":\"sig\"},{\"type\":\"text\",\"text\":\"Hello\"},{\"type\":\"text\",\"text\":\""
            + " world\"},"
            + "{\"type\":\"tool_use\",\"id\":\"tu_1\",\"name\":\"get_weather\",\"input\":{\"city\":\"HZ\"}}],"
            + "\"stop_reason\":\"tool_use\",\"stop_sequence\":null,"
            + "\"usage\":{\"input_tokens\":10,\"output_tokens\":7,\"cache_read_input_tokens\":5,"
            + "\"server_tool_use\":{\"web_search_requests\":2},\"cache_creation\":{\"ephemeral_5m_input_tokens\":3},"
            + "\"prompt_tokens_details\":{\"cached_tokens\":5}}}";
    AnthropicMessage m = JsonSupport.mapper().readValue(wire, AnthropicMessage.class);
    assertEquals("Hello world", m.text());
    assertEquals(4, m.getContent().size());
    assertEquals("sig", m.getContent().get(0).getSignature());
    assertEquals("HZ", m.getContent().get(3).getInput().get("city"));
    assertEquals("tool_use", m.getStopReason());
    assertNull(m.getStopSequence());
    assertEquals(10, m.getUsage().getInputTokens());
    assertEquals(5, m.getUsage().getCacheReadInputTokens());
    assertEquals(2, m.getUsage().getServerToolUse().getWebSearchRequests());
    assertEquals(3, m.getUsage().getCacheCreation().getEphemeral5mInputTokens());
  }

  @Test
  void contentBlockSearchResultsTypedView() throws Exception {
    AnthropicContentBlock block =
        JsonSupport.mapper()
            .readValue(
                "{\"type\":\"web_search_tool_result\",\"tool_use_id\":\"tu_1\",\"content\":["
                    + "{\"type\":\"web_search_result\",\"title\":\"T\",\"url\":\"https://x\",\"page_age\":\"2d\"},"
                    + "{\"type\":\"web_search_tool_result_error\",\"error_code\":\"unavailable\"}]}",
                AnthropicContentBlock.class);
    List<WebSearchResult> results = block.searchResults();
    assertEquals(2, results.size()); // 宽容：error 元素也解析为 WebSearchResult（extra 保留 error_code）
    assertEquals("T", results.get(0).getTitle());
    assertEquals("2d", results.get(0).getPageAge());
    assertNotNull(results.get(1).getExtra().get("error_code"));
    // content 非列表 → 空
    AnthropicContentBlock textBlock =
        JsonSupport.mapper()
            .readValue(
                "{\"type\":\"tool_result\",\"tool_use_id\":\"tu_1\",\"content\":\"plain\"}",
                AnthropicContentBlock.class);
    assertTrue(textBlock.searchResults().isEmpty());
  }

  @Test
  void streamEventPermissive() throws Exception {
    AnthropicStreamEvent e =
        JsonSupport.mapper()
            .readValue(
                "{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"Hi\"}}",
                AnthropicStreamEvent.class);
    assertEquals("content_block_delta", e.getType());
    assertEquals(Integer.valueOf(0), e.getIndex());
    assertEquals("text_delta", e.getDelta().get("type"));
    AnthropicStreamEvent start =
        JsonSupport.mapper()
            .readValue(
                "{\"type\":\"message_start\",\"message\":{\"id\":\"msg_1\",\"usage\":{\"input_tokens\":10}}}",
                AnthropicStreamEvent.class);
    assertEquals(10, start.getMessagePayload().getUsage().getInputTokens());
    AnthropicStreamEvent ping =
        JsonSupport.mapper().readValue("{\"type\":\"ping\"}", AnthropicStreamEvent.class);
    assertEquals("ping", ping.getType());
  }

  @Test
  void configsSerializeToWireShape() {
    ObjectMapper m = JsonSupport.mapper();
    assertEquals(
        "enabled",
        m.valueToTree(ThinkingConfig.builder().type("enabled").build()).path("type").asText());
    assertFalse(
        m.valueToTree(ThinkingConfig.builder().type("enabled").build()).has("budget_tokens"));
    assertEquals(
        1024,
        m.valueToTree(ThinkingConfig.builder().budgetTokens(1024).build())
            .path("budget_tokens")
            .asInt());
    assertEquals(
        "high",
        m.valueToTree(OutputConfig.builder().effort("high").build()).path("effort").asText());
    JsonNode cc = m.valueToTree(CacheControl.builder().ttl("1h").build());
    assertEquals("ephemeral", cc.path("type").asText());
    assertEquals("1h", cc.path("ttl").asText());
  }

  @Test
  void unknownFieldsRetainedEverywhere() throws Exception {
    AnthropicMessage m =
        JsonSupport.mapper()
            .readValue(
                "{\"id\":\"msg_1\",\"content\":[{\"type\":\"future_block\",\"new_field\":1}],\"x_tools\":{}}",
                AnthropicMessage.class);
    assertNotNull(m.getExtra().get("x_tools"));
    assertNotNull(m.getContent().get(0).getExtra().get("new_field"));
  }
}
