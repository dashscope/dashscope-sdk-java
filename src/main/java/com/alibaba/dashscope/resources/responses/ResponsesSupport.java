// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.responses;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.shared.Deprecation;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.responses.ResponseCreateParams;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Responses wire helpers: flat create-body assembly with local validation (spec §2.1/§2.5) and the
 * session-cache header switch. Only whitelisted params are sent — no pass-through channel.
 */
public final class ResponsesSupport {
  public static final String MODULE = "responses2";
  public static final String PATH = "/responses";

  private static final Logger LOG = LoggerFactory.getLogger(ResponsesSupport.class);

  private ResponsesSupport() {}

  /** Validates params and builds the flat create body; {@code stream} is always written. */
  public static ObjectNode buildBody(ResponseCreateParams p, boolean stream) {
    if (p.getModel() == null || p.getModel().trim().isEmpty()) {
      throw new IllegalArgumentException("model must be a non-empty string");
    }
    if (p.getInput() == null) {
      throw new IllegalArgumentException("input is required");
    }
    if (p.getPreviousResponseId() != null && p.getConversation() != null) {
      throw new IllegalArgumentException(
          "previous_response_id and conversation are mutually exclusive");
    }
    ObjectMapper mapper = JsonSupport.mapper();
    JsonNode input;
    if (p.getInput() instanceof String) {
      input = TextNode.valueOf((String) p.getInput());
    } else if (p.getInput() instanceof List) {
      ArrayNode items = mapper.createArrayNode();
      for (Object item : (List<?>) p.getInput()) {
        items.add(mapper.valueToTree(item));
      }
      validateFunctionCallOutputs(items);
      input = items;
    } else {
      throw new IllegalArgumentException("input must be a string or a list of items");
    }
    ObjectNode body = mapper.createObjectNode();
    body.put("model", p.getModel());
    body.set("input", input);
    body.put("stream", stream);
    if (p.getInstructions() != null) {
      body.put("instructions", p.getInstructions());
    }
    if (p.getPreviousResponseId() != null) {
      body.put("previous_response_id", p.getPreviousResponseId());
    }
    if (p.getConversation() != null) {
      body.put("conversation", p.getConversation());
    }
    if (p.getStore() != null) {
      body.put("store", p.getStore());
    }
    if (p.getToolChoice() != null) {
      body.set(
          "tool_choice",
          p.getToolChoice() instanceof String
              ? TextNode.valueOf((String) p.getToolChoice())
              : mapper.valueToTree(p.getToolChoice()));
    }
    if (p.getParallelToolCalls() != null) {
      body.put("parallel_tool_calls", p.getParallelToolCalls());
    }
    if (p.getTemperature() != null) {
      body.put("temperature", p.getTemperature());
    }
    if (p.getTopP() != null) {
      body.put("top_p", p.getTopP());
    }
    if (p.getMaxOutputTokens() != null) {
      body.put("max_output_tokens", p.getMaxOutputTokens());
    }
    if (p.getEnableThinking() != null) {
      Deprecation.warnOnce(
          LOG,
          "responses.enable_thinking",
          "enable_thinking is deprecated on the Responses API; use reasoning.effort instead");
      body.put("enable_thinking", p.getEnableThinking());
    }
    if (p.getTools() != null) {
      ArrayNode tools = mapper.createArrayNode();
      for (Object tool : p.getTools()) {
        tools.add(mapper.valueToTree(tool));
      }
      body.set("tools", tools);
    }
    if (p.getReasoning() != null) {
      body.set("reasoning", mapper.valueToTree(p.getReasoning()));
    }
    if (p.getPromptCacheOptions() != null) {
      body.set("prompt_cache_options", mapper.valueToTree(p.getPromptCacheOptions()));
    }
    if (p.getOcrOptions() != null) {
      body.set("ocr_options", mapper.valueToTree(p.getOcrOptions()));
    }
    if (p.getText() != null) {
      body.set("text", mapper.valueToTree(p.getText()));
    }
    return body;
  }

  /** null keeps opts untouched; non-null sets the session-cache header (never a body field). */
  public static RequestOptions withSessionCache(RequestOptions opts, Boolean sessionCache) {
    if (sessionCache == null) {
      return opts;
    }
    return opts.toBuilder()
        .header("x-dashscope-session-cache", sessionCache ? "enable" : "disable")
        .build();
  }

  /** Every function_call_output must immediately follow its matching function_call. */
  private static void validateFunctionCallOutputs(ArrayNode items) {
    for (int i = 0; i < items.size(); i++) {
      JsonNode item = items.get(i);
      if (!"function_call_output".equals(textOrNull(item, "type"))) {
        continue;
      }
      JsonNode prev = i > 0 ? items.get(i - 1) : null;
      if (prev == null
          || !"function_call".equals(textOrNull(prev, "type"))
          || !Objects.equals(textOrNull(prev, "call_id"), textOrNull(item, "call_id"))) {
        throw new IllegalArgumentException(
            "each function_call_output must immediately follow its matching function_call "
                + "(same call_id) in the input array");
      }
    }
  }

  private static String textOrNull(JsonNode node, String field) {
    JsonNode value = node.get(field);
    return value != null && value.isTextual() ? value.textValue() : null;
  }
}
