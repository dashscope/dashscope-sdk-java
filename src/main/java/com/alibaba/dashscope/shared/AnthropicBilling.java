// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.shared;

import com.alibaba.dashscope.transport.JsonSupport;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Web-search billing identifier injection (spec §4.2). Server-side web search only fires when the
 * system prompt carries {@link #WEB_SEARCH_BILLING_HEADER}; the SDK injects it when a web_search
 * server tool is declared (a caller-provided marker wins). Mirrors the Python protocols.anthropic
 * helpers so both Anthropic paths behave identically.
 */
public final class AnthropicBilling {
  public static final String WEB_SEARCH_BILLING_HEADER =
      "x-anthropic-billing-header: cc_entrypoint=cli;";

  private static final String MARKER = "x-anthropic-billing-header";

  private AnthropicBilling() {}

  /** True only for name=="web_search" plus a date-suffixed web_search_* type. */
  public static boolean detectWebSearchTool(JsonNode tools) {
    if (tools == null || !tools.isArray()) {
      return false;
    }
    for (JsonNode tool : tools) {
      if (tool.isObject()
          && "web_search".equals(tool.path("name").asText(null))
          && tool.path("type").asText("").startsWith("web_search")) {
        return true;
      }
    }
    return false;
  }

  public static boolean systemHasBillingHeader(JsonNode system) {
    if (system == null) {
      return false;
    }
    if (system.isTextual()) {
      return system.asText().contains(MARKER);
    }
    if (system.isArray()) {
      for (JsonNode block : system) {
        if (block.isObject() && block.path("text").asText("").contains(MARKER)) {
          return true;
        }
      }
    }
    return false;
  }

  /** Injects the marker as its own text block; returns system unchanged when not needed. */
  public static JsonNode ensureBillingHeader(JsonNode system, JsonNode tools) {
    if (!detectWebSearchTool(tools) || systemHasBillingHeader(system)) {
      return system;
    }
    ObjectNode marker = JsonSupport.mapper().createObjectNode();
    marker.put("type", "text");
    marker.put("text", WEB_SEARCH_BILLING_HEADER);
    ArrayNode out = JsonSupport.mapper().createArrayNode();
    if (system == null || system.isNull() || system.isMissingNode()) {
      out.add(marker);
      return out;
    }
    if (system.isTextual()) {
      ObjectNode text = JsonSupport.mapper().createObjectNode();
      text.put("type", "text");
      text.put("text", system.asText());
      out.add(text);
      out.add(marker);
      return out;
    }
    if (system.isArray()) {
      out.addAll((ArrayNode) system);
      out.add(marker);
      return out;
    }
    return system;
  }
}
