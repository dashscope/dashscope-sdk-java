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
 * AgentStudio's private Jackson mapper and response parsing (design §7).
 *
 * <p>Configuration mirrors the shared 3.0 mapper in {@code JsonSupport} — field-level (de)
 * erialization for the Lombok models, unknown properties ignored — plus two additions: {@code
 * NON_NULL} inclusion to preserve the Gson-era wire shape of serialized models, and adapters for
 * the polymorphic {@link ContentBlock} hierarchy and the public signatures that still expose Gson
 * trees (Message raw-JSON accessors, DataContent.data, SessionEvents.send's event list). The shared
 * global mapper stays untouched.
 */
public final class AgentStudioJson {
  private static final ObjectMapper MAPPER = buildMapper();

  private AgentStudioJson() {}

  private static ObjectMapper buildMapper() {
    ObjectMapper mapper =
        new ObjectMapper()
            // Gson parity: only fields participate in (de)serialization. Hand-written helper
            // getters/setters on the models (Message.getError() etc.) must never clash with
            // Lombok-generated accessors, and Lombok accessors must not leak camelCase aliases.
            .setVisibility(PropertyAccessor.FIELD, JsonAutoDetect.Visibility.ANY)
            .setVisibility(PropertyAccessor.GETTER, JsonAutoDetect.Visibility.NONE)
            .setVisibility(PropertyAccessor.SETTER, JsonAutoDetect.Visibility.NONE)
            .setVisibility(PropertyAccessor.IS_GETTER, JsonAutoDetect.Visibility.NONE)
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
            .setSerializationInclusion(JsonInclude.Include.NON_NULL);
    SimpleModule module = new SimpleModule("agentstudio");
    module.addDeserializer(ContentBlock.class, new ContentBlock.Deserializer());
    // Gson-tree adapters for the public signatures that still expose Gson types. Registered for
    // every concrete shape so declared-field lookup never misses.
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
   * Deserialize a transport response envelope into a model. The whole body maps onto the model
   * (agentstudio responses are flat); an empty body parses as an empty object, matching the fork's
   * treatment of no-payload responses. Gson {@code TypeToken} types work — they are standard {@link
   * java.lang.reflect.ParameterizedType}s.
   */
  public static <T> T fromEnvelope(ResponseEnvelope envelope, Type type) {
    JsonNode body = envelope.getBody();
    if (body == null) {
      body = MAPPER.createObjectNode();
    }
    return MAPPER.convertValue(body, MAPPER.getTypeFactory().constructType(type));
  }
}
