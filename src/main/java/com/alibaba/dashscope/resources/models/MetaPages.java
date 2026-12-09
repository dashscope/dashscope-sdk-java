// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.models;

import com.alibaba.dashscope.transport.JsonSupport;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Shared page lifter for the read-only meta sub-resources ({@code /models/limits}, {@code
 * /models/permissions}): same envelope shapes as the catalog list, default page size 20, only
 * object elements are kept as items.
 */
final class MetaPages {
  private MetaPages() {}

  /** Parsed page skeleton; items stay as JsonNode until the resource converts them. */
  static final class MetaPage {
    final int pageNo;
    final int pageSize;
    final int total;
    final boolean totalUnknown;
    final boolean terminal;
    final List<JsonNode> items;

    MetaPage(
        int pageNo,
        int pageSize,
        int total,
        boolean totalUnknown,
        List<JsonNode> items,
        boolean terminal) {
      this.pageNo = pageNo;
      this.pageSize = pageSize;
      this.total = total;
      this.totalUnknown = totalUnknown;
      this.terminal = terminal;
      this.items = items;
    }
  }

  static MetaPage lift(JsonNode body, String itemsKey) {
    JsonNode data = null;
    if (body != null) {
      JsonNode output = body.get("output");
      data = output != null ? output : body.get("data");
    }
    if (data != null && data.isObject()) {
      List<JsonNode> items = objectItems(data.get(itemsKey));
      JsonNode total = data.get("total");
      boolean totalUnknown = total == null || !total.isNumber();
      return new MetaPage(
          intOr(data.get("page_no"), 1),
          intOr(data.get("page_size"), 20),
          totalUnknown ? items.size() : total.asInt(),
          totalUnknown,
          items,
          false);
    }
    if (data != null && data.isArray()) {
      // A bare array is the whole list in one terminal page: no continuation even when the
      // array outgrows the requested page size.
      List<JsonNode> items = objectItems(data);
      return new MetaPage(1, Math.max(items.size(), 1), items.size(), false, items, true);
    }
    return new MetaPage(1, 20, 0, false, Collections.emptyList(), false);
  }

  static <T> List<T> convert(List<JsonNode> items, Class<T> type) {
    List<T> out = new ArrayList<>();
    for (JsonNode item : items) {
      out.add(JsonSupport.mapper().convertValue(item, type));
    }
    return out;
  }

  private static List<JsonNode> objectItems(JsonNode array) {
    List<JsonNode> items = new ArrayList<>();
    if (array != null && array.isArray()) {
      for (JsonNode item : array) {
        if (item.isObject()) {
          items.add(item);
        }
      }
    }
    return items;
  }

  private static int intOr(JsonNode node, int fallback) {
    return node != null && node.isNumber() ? node.asInt() : fallback;
  }
}
