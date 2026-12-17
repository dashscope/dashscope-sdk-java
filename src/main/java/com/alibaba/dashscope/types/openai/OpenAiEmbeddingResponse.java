// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.openai;

import com.alibaba.dashscope.types.common.ResponseBase;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;

/** OpenAI-compatible embeddings answer: {@code data[].embedding} plus model/object/usage/id. */
public final class OpenAiEmbeddingResponse extends ResponseBase {
  @JsonProperty("data")
  private List<Item> data;

  @JsonProperty("model")
  private String model;

  @JsonProperty("object")
  private String object;

  @JsonProperty("usage")
  private Usage usage;

  @JsonProperty("id")
  private String id;

  public List<Item> getData() {
    return data;
  }

  public String getModel() {
    return model;
  }

  public String getObject() {
    return object;
  }

  public Usage getUsage() {
    return usage;
  }

  public String getId() {
    return id;
  }

  /** One embedding vector with its input position. */
  public static final class Item {
    /**
     * Raw {@code embedding} payload: a float array, or a base64 string when the request asked for
     * {@code encoding_format=base64}.
     */
    @JsonProperty("embedding")
    private JsonNode embedding;

    @JsonProperty("index")
    private Integer index;

    @JsonProperty("object")
    private String object;

    /** Float-array embedding, or null when the server answered with base64. */
    public List<Double> getEmbedding() {
      if (embedding == null || !embedding.isArray()) {
        return null;
      }
      List<Double> values = new ArrayList<>(embedding.size());
      for (JsonNode value : embedding) {
        values.add(value.asDouble());
      }
      return values;
    }

    /** Base64 embedding exactly as sent by the server, or null for a float-array answer. */
    public String getEmbeddingBase64() {
      return embedding != null && embedding.isTextual() ? embedding.asText() : null;
    }

    public Integer getIndex() {
      return index;
    }

    public String getObject() {
      return object;
    }
  }

  /** Token usage of the embedding call. */
  public static final class Usage {
    @JsonProperty("prompt_tokens")
    private Long promptTokens;

    @JsonProperty("total_tokens")
    private Long totalTokens;

    public Long getPromptTokens() {
      return promptTokens;
    }

    public Long getTotalTokens() {
      return totalTokens;
    }
  }
}
