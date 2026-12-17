// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.transport;

import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Ordered multi-value query parameters. Repeated keys go out in insertion order, so array filters
 * keep their wire shape ({@code capabilities=TG&capabilities=Reasoning}). Null values are skipped
 * (the SDK convention); a null value list adds nothing.
 */
public final class QueryParams {
  private final LinkedHashMap<String, List<String>> values = new LinkedHashMap<>();

  private QueryParams() {}

  public static QueryParams create() {
    return new QueryParams();
  }

  /**
   * Copy a single-value map, preserving its iteration order. Null-valued entries are skipped; a raw
   * map handed straight to the HTTP layer used to emit a bare {@code key} without {@code =}.
   */
  public static QueryParams of(Map<String, String> query) {
    QueryParams out = new QueryParams();
    if (query != null) {
      for (Map.Entry<String, String> e : query.entrySet()) {
        out.add(e.getKey(), e.getValue());
      }
    }
    return out;
  }

  public QueryParams add(String name, String value) {
    if (value != null) {
      values.computeIfAbsent(name, k -> new ArrayList<>()).add(value);
    }
    return this;
  }

  public QueryParams add(String name, List<String> valueList) {
    if (valueList != null) {
      for (String value : valueList) {
        add(name, value);
      }
    }
    return this;
  }

  /**
   * Flattened entries in insertion order: one entry per (key, value) pair, repeated keys adjacent.
   */
  public List<Map.Entry<String, String>> entries() {
    List<Map.Entry<String, String>> out = new ArrayList<>();
    for (Map.Entry<String, List<String>> e : values.entrySet()) {
      for (String value : e.getValue()) {
        out.add(new AbstractMap.SimpleImmutableEntry<>(e.getKey(), value));
      }
    }
    return out;
  }

  /** Key insertion order and per-key value order preserved; lists are unmodifiable views. */
  public Map<String, List<String>> asMap() {
    LinkedHashMap<String, List<String>> out = new LinkedHashMap<>();
    for (Map.Entry<String, List<String>> e : values.entrySet()) {
      out.put(e.getKey(), Collections.unmodifiableList(e.getValue()));
    }
    return out;
  }

  public boolean isEmpty() {
    return values.isEmpty();
  }
}
