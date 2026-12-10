// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.messages;

import com.alibaba.dashscope.errors.DashScopeException;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.messages.AnthropicMessage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeSet;

/**
 * Reassembles native Messages SSE events into a final {@link AnthropicMessage} (spec §4.4).
 * Anthropic streams carry no terminal full-message event: message_start seeds the skeleton,
 * content_block_start opens a block, content_block_delta appends text/thinking/signature or
 * tool-input JSON fragments, message_delta supplies stop_reason + usage, message_stop ends it.
 * Usage merges by wire field presence (Python exclude_unset): a message_delta carrying only
 * output_tokens never zeroes the message_start input/cache counters. Standalone and unit-testable;
 * feed raw frames, then {@link #build()}.
 */
public final class MessageBuilder {
  private final ObjectNode skeleton = JsonSupport.mapper().createObjectNode();
  private final Map<Integer, ObjectNode> blocks = new HashMap<>();
  private final Map<Integer, StringBuilder> jsonBuffers = new HashMap<>();
  private final ObjectNode usage = JsonSupport.mapper().createObjectNode();
  private String stopReason;
  private String stopSequence;
  private boolean sawStop;

  /** Feeds one raw SSE frame; ping / unknown / error frames carry nothing to aggregate. */
  public void feed(JsonNode event) {
    String type = event.path("type").asText("");
    switch (type) {
      case "message_start":
        onMessageStart(event.path("message"));
        break;
      case "content_block_start":
        onBlockStart(event);
        break;
      case "content_block_delta":
        onBlockDelta(event);
        break;
      case "content_block_stop":
        onBlockStop(event);
        break;
      case "message_delta":
        onMessageDelta(event);
        break;
      case "message_stop":
        sawStop = true;
        break;
      default:
        break;
    }
  }

  private void onMessageStart(JsonNode message) {
    if (!message.isObject()) {
      return;
    }
    for (String field : new String[] {"id", "type", "role", "model"}) {
      if (message.hasNonNull(field)) {
        skeleton.set(field, message.get(field));
      }
    }
    mergeUsage(message.path("usage"));
  }

  private void onBlockStart(JsonNode event) {
    if (!event.hasNonNull("index")) {
      return;
    }
    int index = event.get("index").asInt();
    JsonNode start = event.get("content_block");
    ObjectNode block =
        start != null && start.isObject()
            ? ((ObjectNode) start).deepCopy()
            : JsonSupport.mapper().createObjectNode();
    blocks.put(index, block);
    if ("tool_use".equals(block.path("type").asText(""))) {
      // tool_use input arrives incrementally via input_json_delta; server_tool_use /
      // web_search_tool_result carry complete input/content in this start event.
      jsonBuffers.put(index, new StringBuilder());
      if (!block.hasNonNull("input")) {
        block.set("input", JsonSupport.mapper().createObjectNode());
      }
    }
  }

  private void onBlockDelta(JsonNode event) {
    if (!event.hasNonNull("index")) {
      return;
    }
    int index = event.get("index").asInt();
    JsonNode delta = event.path("delta");
    ObjectNode block = blocks.get(index);
    if (block == null) {
      block = JsonSupport.mapper().createObjectNode();
      blocks.put(index, block);
    }
    String deltaType = delta.path("type").asText("");
    switch (deltaType) {
      case "text_delta":
        block.put("text", block.path("text").asText("") + delta.path("text").asText(""));
        break;
      case "thinking_delta":
        block.put(
            "thinking", block.path("thinking").asText("") + delta.path("thinking").asText(""));
        break;
      case "signature_delta":
        block.put("signature", delta.path("signature").asText(""));
        break;
      case "input_json_delta":
        StringBuilder buffer = jsonBuffers.get(index);
        if (buffer == null) {
          buffer = new StringBuilder();
          jsonBuffers.put(index, buffer);
        }
        buffer.append(delta.path("partial_json").asText(""));
        break;
      default:
        break;
    }
  }

  private void onBlockStop(JsonNode event) {
    if (!event.hasNonNull("index")) {
      return;
    }
    int index = event.get("index").asInt();
    StringBuilder buffer = jsonBuffers.remove(index);
    if (buffer != null) {
      finalizeJsonBlock(index, buffer.toString());
    }
  }

  private void finalizeJsonBlock(int index, String raw) {
    ObjectNode block = blocks.get(index);
    if (block == null) {
      block = JsonSupport.mapper().createObjectNode();
      blocks.put(index, block);
    }
    if (!raw.trim().isEmpty()) {
      block.set("input", parseToolJson(raw));
    } else {
      JsonNode input = block.get("input");
      if (input == null || input.isNull() || (input.isObject() && input.size() == 0)) {
        block.set("input", JsonSupport.mapper().createObjectNode());
      }
    }
  }

  private static JsonNode parseToolJson(String raw) {
    try {
      JsonNode parsed = JsonSupport.mapper().readTree(raw);
      return parsed != null && parsed.isObject() ? parsed : JsonSupport.mapper().createObjectNode();
    } catch (IOException e) {
      return JsonSupport.mapper().createObjectNode();
    }
  }

  private void onMessageDelta(JsonNode event) {
    JsonNode delta = event.path("delta");
    if (delta.has("stop_reason")) {
      stopReason = delta.get("stop_reason").isNull() ? null : delta.get("stop_reason").asText();
    }
    if (delta.has("stop_sequence")) {
      stopSequence =
          delta.get("stop_sequence").isNull() ? null : delta.get("stop_sequence").asText();
    }
    mergeUsage(event.path("usage"));
  }

  /** Field-presence merge = Python exclude_unset: absent counters are never written as zero. */
  private void mergeUsage(JsonNode incoming) {
    if (!incoming.isObject()) {
      return;
    }
    incoming.fieldNames().forEachRemaining(name -> usage.set(name, incoming.get(name)));
  }

  /** Builds the final message; throws when the stream ended without message_stop. */
  public AnthropicMessage build() {
    if (!sawStop) {
      throw new DashScopeException("message stream ended without a message_stop event");
    }
    for (Map.Entry<Integer, StringBuilder> entry : jsonBuffers.entrySet()) {
      finalizeJsonBlock(entry.getKey(), entry.getValue().toString());
    }
    jsonBuffers.clear();
    ObjectNode out = skeleton.deepCopy();
    ArrayNode content = out.putArray("content");
    for (Integer index : new TreeSet<>(blocks.keySet())) {
      content.add(blocks.get(index));
    }
    if (stopReason != null) {
      out.put("stop_reason", stopReason);
    }
    if (stopSequence != null) {
      out.put("stop_sequence", stopSequence);
    }
    if (usage.size() > 0) {
      out.set("usage", usage);
    }
    return JsonSupport.mapper().convertValue(out, AnthropicMessage.class);
  }
}
