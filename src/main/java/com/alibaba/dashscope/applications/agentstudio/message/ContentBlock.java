// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.message;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.deser.std.StdDeserializer;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
public abstract class ContentBlock {
  @JsonProperty("type")
  private String type;

  @Data
  @EqualsAndHashCode(callSuper = true)
  public static class Text extends ContentBlock {
    @JsonProperty("text")
    private String text;

    @JsonProperty("citations")
    private List<Citation> citations;
  }

  @Data
  public static class Citation {
    @JsonProperty("url")
    private String url;

    @JsonProperty("title")
    private String title;

    @JsonProperty("cited_text")
    private String citedText;
  }

  @Data
  @EqualsAndHashCode(callSuper = true)
  public static class Image extends ContentBlock {
    @JsonProperty("image_url")
    private String imageUrl;

    @JsonProperty("file_id")
    private String fileId;

    @JsonProperty("image_data")
    private String imageData;

    @JsonProperty("media_type")
    private String mediaType;
  }

  @Data
  @EqualsAndHashCode(callSuper = true)
  public static class Audio extends ContentBlock {
    @JsonProperty("data")
    private String data;

    @JsonProperty("format")
    private String format;

    @JsonProperty("file_id")
    private String fileId;
  }

  @Data
  @EqualsAndHashCode(callSuper = true)
  public static class DataContent extends ContentBlock {
    @JsonProperty("data")
    private JsonObject data;

    @JsonProperty("name")
    private String name;

    @JsonProperty("title")
    private String title;

    @JsonProperty("context")
    private String context;
  }

  @Data
  @EqualsAndHashCode(callSuper = true)
  public static class File extends ContentBlock {
    @JsonProperty("file_url")
    private String fileUrl;

    @JsonProperty("file_id")
    private String fileId;

    @JsonProperty("file_data")
    private String fileData;

    @JsonProperty("media_type")
    private String mediaType;

    @JsonProperty("filename")
    private String filename;
  }

  @Data
  @EqualsAndHashCode(callSuper = true)
  public static class Refusal extends ContentBlock {
    @JsonProperty("refusal")
    private String refusal;
  }

  @Data
  @EqualsAndHashCode(callSuper = true)
  public static class Error extends ContentBlock {
    @JsonProperty("error_code")
    private String errorCode;

    @JsonProperty("message")
    private String message;
  }

  /** Polymorphic reader: {@code type} selects the concrete class, {@code data} is the fallback. */
  public static class Deserializer extends StdDeserializer<ContentBlock> {
    private static final long serialVersionUID = 1L;
    private static final Map<String, Class<? extends ContentBlock>> REGISTRY = new HashMap<>();

    static {
      REGISTRY.put("text", Text.class);
      REGISTRY.put("image", Image.class);
      REGISTRY.put("audio", Audio.class);
      REGISTRY.put("data", DataContent.class);
      REGISTRY.put("file", File.class);
      REGISTRY.put("refusal", Refusal.class);
      REGISTRY.put("error", Error.class);
    }

    public Deserializer() {
      super(ContentBlock.class);
    }

    @Override
    public ContentBlock deserialize(JsonParser p, DeserializationContext ctxt) throws IOException {
      JsonNode node = p.readValueAsTree();
      if (node == null || !node.isObject()) {
        return null;
      }
      String type = node.path("type").isTextual() ? node.path("type").asText() : null;
      Class<? extends ContentBlock> clazz = type != null ? REGISTRY.get(type) : null;
      if (clazz == null) {
        clazz = DataContent.class;
      }
      return (ContentBlock) p.getCodec().treeToValue(node, clazz);
    }
  }
}
