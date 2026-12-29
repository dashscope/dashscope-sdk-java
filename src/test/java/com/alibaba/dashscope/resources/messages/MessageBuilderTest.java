// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.messages;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.errors.DashScopeException;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.messages.AnthropicContentBlock;
import com.alibaba.dashscope.types.messages.AnthropicMessage;
import org.junit.jupiter.api.Test;

class MessageBuilderTest {
  private static final String START =
      "{\"type\":\"message_start\",\"message\":{\"id\":\"msg_1\",\"type\":\"message\","
          + "\"role\":\"assistant\",\"model\":\"qwen-plus\",\"content\":[],"
          + "\"usage\":{\"input_tokens\":10,\"cache_read_input_tokens\":5}}}";
  private static final String STOP = "{\"type\":\"message_stop\"}";

  private static MessageBuilder feedAll(String... frames) throws Exception {
    MessageBuilder builder = new MessageBuilder();
    for (String frame : frames) {
      builder.feed(JsonSupport.mapper().readTree(frame));
    }
    return builder;
  }

  @Test
  void textAndUsageMergeWithoutZeroing() throws Exception {
    AnthropicMessage m =
        feedAll(
                START,
                "{\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"text\",\"text\":\"\"}}",
                "{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"Hello\"}}",
                "{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\""
                    + " world\"}}",
                "{\"type\":\"content_block_stop\",\"index\":0}",
                "{\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"end_turn\"},\"usage\":{\"output_tokens\":7}}",
                STOP)
            .build();
    assertEquals("msg_1", m.getId());
    assertEquals("Hello world", m.text());
    assertEquals("end_turn", m.getStopReason());
    assertEquals(10, m.getUsage().getInputTokens());
    assertEquals(7, m.getUsage().getOutputTokens());
    assertEquals(5, m.getUsage().getCacheReadInputTokens());
  }

  @Test
  void toolInputJsonAssembledFromFragments() throws Exception {
    AnthropicMessage m =
        feedAll(
                START,
                "{\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"tool_use\",\"id\":\"tu_1\",\"name\":\"get_weather\"}}",
                "{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"input_json_delta\",\"partial_json\":\"{\\\"city\\\":\"}}",
                "{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"input_json_delta\",\"partial_json\":\"\\\"HZ\\\"}\"}}",
                "{\"type\":\"content_block_stop\",\"index\":0}",
                "{\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"tool_use\"},\"usage\":{\"output_tokens\":3}}",
                STOP)
            .build();
    AnthropicContentBlock block = m.getContent().get(0);
    assertEquals("tool_use", block.getType());
    assertEquals("tu_1", block.getId());
    assertEquals("get_weather", block.getName());
    assertEquals("HZ", block.getInput().get("city"));
  }

  @Test
  void blankToolInputFinalizesToEmptyObject() throws Exception {
    AnthropicMessage m =
        feedAll(
                START,
                "{\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"tool_use\",\"id\":\"tu_1\",\"name\":\"noop\"}}",
                "{\"type\":\"content_block_stop\",\"index\":0}",
                "{\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"tool_use\"},\"usage\":{\"output_tokens\":1}}",
                STOP)
            .build();
    assertNotNull(m.getContent().get(0).getInput());
    assertTrue(m.getContent().get(0).getInput().isEmpty());
  }

  @Test
  void thinkingAndSignatureAccumulate() throws Exception {
    AnthropicMessage m =
        feedAll(
                START,
                "{\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"thinking\",\"thinking\":\"\"}}",
                "{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"thinking_delta\",\"thinking\":\"a\"}}",
                "{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"thinking_delta\",\"thinking\":\"b\"}}",
                "{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"signature_delta\",\"signature\":\"sig\"}}",
                "{\"type\":\"content_block_stop\",\"index\":0}",
                "{\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"end_turn\"},\"usage\":{\"output_tokens\":2}}",
                STOP)
            .build();
    assertEquals("ab", m.getContent().get(0).getThinking());
    assertEquals("sig", m.getContent().get(0).getSignature());
  }

  @Test
  void missingMessageStopThrows() throws Exception {
    MessageBuilder builder = feedAll(START);
    DashScopeException e = assertThrows(DashScopeException.class, builder::build);
    assertEquals("message stream ended without a message_stop event", e.getMessage());
  }

  @Test
  void buildFinalizesPendingJsonBuffers() throws Exception {
    // content_block_stop 缺失时 build() 兜底 finalize（镜像 Python build 的 for 循环）。
    AnthropicMessage m =
        feedAll(
                START,
                "{\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"tool_use\",\"id\":\"tu_1\",\"name\":\"f\"}}",
                "{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"input_json_delta\",\"partial_json\":\"{\\\"k\\\":1}\"}}",
                STOP)
            .build();
    assertEquals(1, ((Number) m.getContent().get(0).getInput().get("k")).intValue());
  }

  @Test
  void serverToolResultKeptVerbatimAndPingIgnored() throws Exception {
    AnthropicMessage m =
        feedAll(
                START,
                "{\"type\":\"ping\"}",
                "{\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"web_search_tool_result\",\"tool_use_id\":\"srv_1\",\"content\":[{\"type\":\"web_search_result\",\"title\":\"T\",\"url\":\"https://e.com\",\"encrypted_content\":\"enc\"}]}}",
                "{\"type\":\"content_block_stop\",\"index\":0}",
                "{\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"end_turn\"},\"usage\":{\"output_tokens\":2}}",
                STOP)
            .build();
    AnthropicContentBlock block = m.getContent().get(0);
    assertNull(block.getInput());
    assertEquals(1, block.searchResults().size());
    assertEquals("T", block.searchResults().get(0).getTitle());
    assertEquals("enc", block.searchResults().get(0).getEncryptedContent());
  }
}
