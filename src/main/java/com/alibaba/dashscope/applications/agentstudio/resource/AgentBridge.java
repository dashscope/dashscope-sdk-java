// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.resource;

import com.alibaba.dashscope.transport.JsonSupport;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.deser.std.StdDeserializer;
import com.fasterxml.jackson.databind.ser.std.StdSerializer;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Map;

/**
 * Gson-tree <-> Jackson-tree bridge, registered on the AgentStudio mapper so fields declared with
 * Gson types (Message raw accessors, DataContent.data, the send event list) (de)serialize
 * transparently.
 */
public final class AgentBridge {
  private AgentBridge() {}

  /** Gson tree -> Jackson tree. */
  public static JsonNode toJsonNode(JsonElement element) {
    com.fasterxml.jackson.databind.node.JsonNodeFactory factory =
        JsonSupport.mapper().getNodeFactory();
    if (element == null || element.isJsonNull()) {
      return factory.nullNode();
    }
    if (element.isJsonObject()) {
      com.fasterxml.jackson.databind.node.ObjectNode out = factory.objectNode();
      for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet()) {
        out.set(entry.getKey(), toJsonNode(entry.getValue()));
      }
      return out;
    }
    if (element.isJsonArray()) {
      com.fasterxml.jackson.databind.node.ArrayNode out = factory.arrayNode();
      for (JsonElement item : element.getAsJsonArray()) {
        out.add(toJsonNode(item));
      }
      return out;
    }
    JsonPrimitive primitive = element.getAsJsonPrimitive();
    if (primitive.isString()) {
      return factory.textNode(primitive.getAsString());
    }
    if (primitive.isBoolean()) {
      return factory.booleanNode(primitive.getAsBoolean());
    }
    Number number = primitive.getAsNumber();
    if (number instanceof BigDecimal) {
      return factory.numberNode((BigDecimal) number);
    }
    if (number instanceof BigInteger) {
      return factory.numberNode((BigInteger) number);
    }
    if (number instanceof Double || number instanceof Float) {
      return factory.numberNode(number.doubleValue());
    }
    if (number instanceof Long) {
      return factory.numberNode(number.longValue());
    }
    if (number instanceof Integer || number instanceof Short || number instanceof Byte) {
      return factory.numberNode(number.intValue());
    }
    // LazilyParsedNumber (Gson parsing JSON text): reparse the raw text to keep precision.
    String text = number.toString();
    try {
      return factory.numberNode(new BigInteger(text));
    } catch (NumberFormatException e) {
      return factory.numberNode(new BigDecimal(text));
    }
  }

  /** Jackson tree -> Gson tree. */
  public static JsonElement toJsonElement(JsonNode node) {
    if (node == null || node.isNull()) {
      return JsonNull.INSTANCE;
    }
    if (node.isObject()) {
      JsonObject out = new JsonObject();
      node.fields()
          .forEachRemaining(entry -> out.add(entry.getKey(), toJsonElement(entry.getValue())));
      return out;
    }
    if (node.isArray()) {
      JsonArray out = new JsonArray();
      for (JsonNode item : node) {
        out.add(toJsonElement(item));
      }
      return out;
    }
    if (node.isTextual()) {
      return new JsonPrimitive(node.asText());
    }
    if (node.isBoolean()) {
      return new JsonPrimitive(node.asBoolean());
    }
    if (node.isBigInteger()) {
      return new JsonPrimitive(node.bigIntegerValue());
    }
    if (node.isIntegralNumber() || node.isLong() || node.isInt() || node.isShort()) {
      return new JsonPrimitive(node.asLong());
    }
    if (node.isBigDecimal()) {
      return new JsonPrimitive(node.decimalValue());
    }
    if (node.isNumber()) {
      return new JsonPrimitive(node.asDouble());
    }
    return new JsonPrimitive(node.toString());
  }

  /**
   * Jackson adapter deserializing a subtree directly into a Gson tree. Parameterized on the
   * declared field type so {@code SimpleModule.addDeserializer} accepts one instance per Gson
   * class; the produced tree's shape must match the declared type.
   *
   * @param <T> the concrete Gson tree type the field is declared with
   */
  public static final class JsonElementDeserializer<T extends JsonElement>
      extends StdDeserializer<T> {
    private static final long serialVersionUID = 1L;

    public JsonElementDeserializer(Class<T> clazz) {
      super(clazz);
    }

    @SuppressWarnings("unchecked")
    @Override
    public T deserialize(JsonParser p, DeserializationContext ctxt) throws IOException {
      return (T) toJsonElement(p.readValueAsTree());
    }
  }

  /** Jackson adapter serializing a Gson tree as its Jackson equivalent. */
  public static final class JsonElementSerializer extends StdSerializer<JsonElement> {
    private static final long serialVersionUID = 1L;

    public JsonElementSerializer() {
      super(JsonElement.class);
    }

    @Override
    public void serialize(JsonElement value, JsonGenerator gen, SerializerProvider provider)
        throws IOException {
      provider.defaultSerializeValue(toJsonNode(value), gen);
    }
  }
}
