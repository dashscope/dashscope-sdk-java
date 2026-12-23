/*
 * Copyright (c) 2026 Alibaba Group and its affiliates
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.alibaba.dashscope.applications.cmaas.utils;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonSyntaxException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Thin JSON facade built on Gson (aligned with dashscope-sdk-java). Gson does not serialize null
 * fields by default, mirroring Jackson's NON_NULL semantics that the SDK previously relied on.
 */
public final class Json {

  private static final Gson GSON =
      new GsonBuilder()
          .disableHtmlEscaping()
          .registerTypeAdapterFactory(new CmaasMessageAdapter())
          .create();

  private Json() {}

  public static Gson gson() {
    return GSON;
  }

  public static byte[] toJsonBytes(Object value) {
    try {
      return GSON.toJson(value).getBytes(StandardCharsets.UTF_8);
    } catch (RuntimeException e) {
      throw new JsonParseException("failed to serialize JSON", e);
    }
  }

  public static String toJson(Object value) {
    try {
      return GSON.toJson(value);
    } catch (RuntimeException e) {
      throw new JsonParseException("failed to serialize JSON", e);
    }
  }

  public static <T> T fromJson(byte[] data, Class<T> type) {
    return GSON.fromJson(new String(data, StandardCharsets.UTF_8), type);
  }

  public static <T> T fromJson(String data, Class<T> type) {
    return GSON.fromJson(data, type);
  }

  /**
   * Converts {@code value} into {@code type}. Map targets go through {@link #toObject} instead of
   * Gson's own binding, which would turn every number into a {@code Double} ({@code max_tokens:
   * 100} would reach the gateway as {@code 100.0}).
   */
  @SuppressWarnings("unchecked")
  public static <T> T convert(Object value, Class<T> type) {
    JsonElement tree = GSON.toJsonTree(value);
    if (Map.class.isAssignableFrom(type)) {
      return (T) toObject(tree);
    }
    return GSON.fromJson(tree, type);
  }

  /**
   * Converts a JSON tree into plain Java collections ({@link Map}/{@link List}) while keeping each
   * number's literal form as a {@link BigDecimal}.
   *
   * <p>Gson's {@code Object} binding decodes every JSON number as a {@code Double}, so an integer
   * request parameter would be re-serialized as {@code 100.0}. The gateway decodes parameters into
   * typed Go fields and rejects that, and a stream retry must replay byte-identical ciphertext —
   * both require the original literals to survive the round trip.
   */
  public static Object toObject(JsonElement node) {
    if (node == null || node.isJsonNull()) {
      return null;
    }
    if (node.isJsonObject()) {
      Map<String, Object> map = new LinkedHashMap<>();
      for (Map.Entry<String, JsonElement> entry : node.getAsJsonObject().entrySet()) {
        map.put(entry.getKey(), toObject(entry.getValue()));
      }
      return map;
    }
    if (node.isJsonArray()) {
      List<Object> list = new ArrayList<>();
      for (JsonElement item : node.getAsJsonArray()) {
        list.add(toObject(item));
      }
      return list;
    }
    JsonPrimitive primitive = node.getAsJsonPrimitive();
    if (primitive.isBoolean()) {
      return primitive.getAsBoolean();
    }
    if (primitive.isString()) {
      return primitive.getAsString();
    }
    String literal = primitive.getAsString();
    try {
      return new BigDecimal(literal);
    } catch (NumberFormatException e) {
      throw new JsonParseException("invalid JSON number: " + literal, e);
    }
  }

  public static JsonElement readTree(byte[] data) {
    if (data == null || data.length == 0) {
      return null;
    }
    return parse(new String(data, StandardCharsets.UTF_8));
  }

  public static JsonElement readTree(String data) {
    if (data == null || data.isEmpty()) {
      return null;
    }
    return parse(data);
  }

  private static JsonElement parse(String data) {
    try {
      return JsonParser.parseString(data);
    } catch (JsonSyntaxException e) {
      throw new JsonParseException("failed to parse JSON", e);
    }
  }

  /** Mirrors Jackson's treeToValue: bind a JSON tree into a typed value. */
  public static <T> T treeToValue(JsonElement node, Class<T> type) {
    if (node == null || node.isJsonNull()) {
      return null;
    }
    return GSON.fromJson(node, type);
  }

  /** Mirrors Jackson's valueToTree: serialize a value into a JSON tree. */
  public static JsonElement valueToTree(Object value) {
    return GSON.toJsonTree(value);
  }

  public static boolean isValid(String data) {
    if (data == null || data.isEmpty()) {
      return false;
    }
    try {
      JsonParser.parseString(data);
      return true;
    } catch (RuntimeException e) {
      return false;
    }
  }

  /** Number-preserving {@link #toObject} for values expected to be JSON objects. */
  @SuppressWarnings("unchecked")
  public static Map<String, Object> toMap(Object value) {
    if (value == null) {
      return null;
    }
    JsonElement tree = value instanceof JsonElement ? (JsonElement) value : GSON.toJsonTree(value);
    Object converted = toObject(tree);
    if (converted == null) {
      return null;
    }
    if (!(converted instanceof Map)) {
      throw new JsonParseException("expected a JSON object, got: " + tree);
    }
    return (Map<String, Object>) converted;
  }

  public static JsonObject object() {
    return new JsonObject();
  }

  public static boolean isNullOrMissing(JsonElement node) {
    return node == null || node.isJsonNull();
  }
}
