// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.resource;

import com.alibaba.dashscope.applications.agentstudio.message.ContentBlock;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.PropertyAccessor;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.lang.reflect.Type;

/**
 * AgentStudio's private Jackson mapper and response parsing. Mirrors the shared 3.0 mapper (field
 * access, unknown properties ignored) plus NON_NULL inclusion, the polymorphic {@link ContentBlock}
 * reader, and Gson-tree adapters for the public signatures that expose Gson types.
 */
public final class AgentStudioJson {
  private static final ObjectMapper MAPPER = buildMapper();

  private AgentStudioJson() {}

  /** Serialize nested SDK model fields with their wire names into the public Gson body. */
  public static JsonElement toGsonTree(Object value) {
    return AgentBridge.toJsonElement(MAPPER.valueToTree(value));
  }

  private static ObjectMapper buildMapper() {
    ObjectMapper mapper =
        new ObjectMapper()
            // Gson parity: fields only — helper getters/setters (Message.getError() etc.) must
            // never clash with Lombok accessors or leak camelCase aliases.
            .setVisibility(PropertyAccessor.FIELD, JsonAutoDetect.Visibility.ANY)
            .setVisibility(PropertyAccessor.GETTER, JsonAutoDetect.Visibility.NONE)
            .setVisibility(PropertyAccessor.SETTER, JsonAutoDetect.Visibility.NONE)
            .setVisibility(PropertyAccessor.IS_GETTER, JsonAutoDetect.Visibility.NONE)
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
            .setSerializationInclusion(JsonInclude.Include.NON_NULL);
    SimpleModule module = new SimpleModule("agentstudio");
    module.addDeserializer(ContentBlock.class, new ContentBlock.Deserializer());
    // Gson-tree adapters, registered for every concrete shape so declared-field lookup never
    // misses.
    AgentBridge.JsonElementSerializer elementSerializer = new AgentBridge.JsonElementSerializer();
    module.addDeserializer(
        JsonElement.class, new AgentBridge.JsonElementDeserializer<>(JsonElement.class));
    module.addDeserializer(
        JsonObject.class, new AgentBridge.JsonElementDeserializer<>(JsonObject.class));
    module.addDeserializer(
        JsonArray.class, new AgentBridge.JsonElementDeserializer<>(JsonArray.class));
    module.addDeserializer(
        JsonPrimitive.class, new AgentBridge.JsonElementDeserializer<>(JsonPrimitive.class));
    module.addDeserializer(
        JsonNull.class, new AgentBridge.JsonElementDeserializer<>(JsonNull.class));
    module.addSerializer(JsonElement.class, elementSerializer);
    module.addSerializer(JsonObject.class, elementSerializer);
    module.addSerializer(JsonArray.class, elementSerializer);
    module.addSerializer(JsonPrimitive.class, elementSerializer);
    module.addSerializer(JsonNull.class, elementSerializer);
    mapper.registerModule(module);
    return mapper;
  }

  /** The AgentStudio mapper (Message/ContentBlock models, params' nested model serialization). */
  public static ObjectMapper mapper() {
    return MAPPER;
  }

  /**
   * Deserializes a response envelope into a model; the whole flat body maps onto the model, an
   * empty body parses as an empty object. Accepts Gson {@code TypeToken} types.
   */
  public static <T> T fromEnvelope(ResponseEnvelope envelope, Type type) {
    JsonNode body = envelope.getBody();
    if (body == null) {
      body = MAPPER.createObjectNode();
    }
    return MAPPER.convertValue(body, MAPPER.getTypeFactory().constructType(type));
  }
}
