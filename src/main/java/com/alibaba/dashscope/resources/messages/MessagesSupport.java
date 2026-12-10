// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.messages;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.shared.AnthropicBilling;
import com.alibaba.dashscope.shared.Deprecation;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.messages.MessageCreateParams;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Request-body building for the Anthropic Messages resource (spec §4.1). */
public final class MessagesSupport {
  public static final String MODULE = "messages2";
  public static final String PATH = "/v1/messages";
  public static final String API_VERSION = "2023-06-01";

  private static final Logger LOG = LoggerFactory.getLogger(MessagesSupport.class);

  private MessagesSupport() {}

  public static RequestOptions withAnthropicVersion(RequestOptions options) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    return opts.toBuilder().header("anthropic-version", API_VERSION).build();
  }

  public static ObjectNode buildBody(MessageCreateParams params, boolean stream) {
    String model = params.getModel();
    if (model == null || model.trim().isEmpty()) {
      throw new IllegalArgumentException("model must be a non-empty string");
    }
    if (params.getMaxTokens() == null || params.getMaxTokens() <= 0) {
      throw new IllegalArgumentException("max_tokens must be a positive integer");
    }
    if (params.getMessages() == null || params.getMessages().isEmpty()) {
      throw new IllegalArgumentException("messages must be a non-empty sequence");
    }
    Double temperature = params.getTemperature();
    if (temperature != null && (temperature < 0 || temperature >= 2)) {
      throw new IllegalArgumentException(
          "temperature must be in [0, 2) on the Bailian Messages API "
              + "(the official Anthropic [0, 1] range does not apply)");
    }
    ObjectNode body = JsonSupport.mapper().createObjectNode();
    body.put("model", model);
    body.put("max_tokens", params.getMaxTokens());
    body.set("messages", normalizeItems(params.getMessages()));
    body.put("stream", stream);
    ArrayNode tools = params.getTools() == null ? null : normalizeItems(params.getTools());
    if (tools != null) {
      body.set("tools", tools);
    }
    JsonNode system =
        AnthropicBilling.ensureBillingHeader(normalizeSystem(params.getSystem()), tools);
    if (system != null && !system.isNull()) {
      body.set("system", system);
    }
    if (temperature != null) {
      body.put("temperature", temperature);
    }
    if (params.getTopP() != null) {
      body.put("top_p", params.getTopP());
    }
    if (params.getTopK() != null) {
      body.put("top_k", params.getTopK());
    }
    if (params.getStopSequences() != null) {
      ArrayNode stop = body.putArray("stop_sequences");
      params.getStopSequences().forEach(stop::add);
    }
    if (params.getToolChoice() != null) {
      body.set("tool_choice", normalizeToolChoice(params.getToolChoice()));
    }
    if (params.getThinking() != null) {
      JsonNode thinking = JsonSupport.mapper().valueToTree(params.getThinking());
      if (thinking.hasNonNull("budget_tokens")) {
        Deprecation.warnOnce(
            LOG,
            "messages.thinking.budget_tokens",
            "thinking.budget_tokens is deprecated on the Messages API; "
                + "use output_config.effort instead");
      }
      body.set("thinking", thinking);
    }
    if (params.getOutputConfig() != null) {
      body.set("output_config", JsonSupport.mapper().valueToTree(params.getOutputConfig()));
    }
    if (params.getCacheControl() != null) {
      body.set("cache_control", JsonSupport.mapper().valueToTree(params.getCacheControl()));
    }
    return body;
  }

  private static ArrayNode normalizeItems(List<Object> items) {
    ArrayNode out = JsonSupport.mapper().createArrayNode();
    for (Object item : items) {
      JsonNode node = JsonSupport.mapper().valueToTree(item);
      if (!node.isObject()) {
        throw new IllegalArgumentException("each item must be a mapping or a typed model");
      }
      out.add(node);
    }
    return out;
  }

  @SuppressWarnings("unchecked")
  private static JsonNode normalizeSystem(Object system) {
    if (system == null) {
      return null;
    }
    if (system instanceof String) {
      return JsonSupport.mapper().getNodeFactory().textNode((String) system);
    }
    if (system instanceof JsonNode) {
      return (JsonNode) system;
    }
    if (system instanceof List) {
      return normalizeItems((List<Object>) system);
    }
    throw new IllegalArgumentException("system must be a string or a list of blocks");
  }

  private static JsonNode normalizeToolChoice(Object toolChoice) {
    if (toolChoice instanceof String) {
      ObjectNode out = JsonSupport.mapper().createObjectNode();
      out.put("type", (String) toolChoice);
      return out;
    }
    JsonNode node = JsonSupport.mapper().valueToTree(toolChoice);
    if (!node.isObject()) {
      throw new IllegalArgumentException("tool_choice must be a string, mapping or typed model");
    }
    return node;
  }
}
