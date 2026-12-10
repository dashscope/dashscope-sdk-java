// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.conversations;

import com.alibaba.dashscope.transport.JsonSupport;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Map;

/**
 * Client-side validation + body assembly for Conversations (spec §3.2, mirrors the Python oracle).
 * Public static utilities so tests and sibling services can reuse them.
 */
public final class ConversationValidation {
  private ConversationValidation() {}

  /** null passes through; otherwise ≤16 pairs, keys ≤64 chars, values ≤512 chars, no nulls. */
  public static Map<String, String> validateMetadata(Map<String, String> metadata) {
    if (metadata == null) {
      return null;
    }
    if (metadata.size() > 16) {
      throw new IllegalArgumentException(
          "metadata supports at most 16 key/value pairs (got " + metadata.size() + ")");
    }
    for (Map.Entry<String, String> entry : metadata.entrySet()) {
      String key = entry.getKey();
      if (key == null || key.length() > 64) {
        throw new IllegalArgumentException(
            "metadata keys must be strings of at most 64 characters");
      }
      String value = entry.getValue();
      if (value == null || value.length() > 512) {
        throw new IllegalArgumentException(
            "metadata values must be strings of at most 512 characters");
      }
    }
    return metadata;
  }

  /** Each item must serialize to a JSON object; at most 20 entries per call. */
  public static ArrayNode normalizeItems(List<Object> items) {
    if (items.size() > 20) {
      throw new IllegalArgumentException(
          "items supports at most 20 entries per call (got " + items.size() + ")");
    }
    ArrayNode array = JsonSupport.mapper().createArrayNode();
    for (Object item : items) {
      JsonNode node = JsonSupport.mapper().valueToTree(item);
      if (!node.isObject()) {
        throw new IllegalArgumentException("each item must be a mapping or a typed model");
      }
      array.add(node);
    }
    return array;
  }

  /** Create body: metadata/items both optional; an empty items list is never sent (Python). */
  public static ObjectNode buildCreateBody(Map<String, String> metadata, List<Object> items) {
    ObjectNode body = JsonSupport.mapper().createObjectNode();
    if (metadata != null) {
      body.set("metadata", JsonSupport.mapper().valueToTree(validateMetadata(metadata)));
    }
    if (items != null) {
      ArrayNode normalized = normalizeItems(items);
      if (normalized.size() > 0) {
        body.set("items", normalized);
      }
    }
    return body;
  }

  /** Items-add body: items required and non-empty. */
  public static ObjectNode buildItemsBody(List<Object> items) {
    if (items == null) {
      throw new IllegalArgumentException("items is required");
    }
    if (items.isEmpty()) {
      throw new IllegalArgumentException("items must not be empty");
    }
    ObjectNode body = JsonSupport.mapper().createObjectNode();
    body.set("items", normalizeItems(items));
    return body;
  }
}
