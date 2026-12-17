// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.openai;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Parameters for the OpenAI-compatible embeddings endpoint ({@code openai().embeddings().create}).
 * Flat wire shape: model / input (string or string array) / dimensions / encoding_format.
 * Multimodal embedding models and sparse output are not supported by the compatible endpoint.
 */
public final class OpenAiEmbeddingCreateParams {
  private final String model;
  private final Object input;
  private final Integer dimensions;
  private final String encodingFormat;
  private final Map<String, Object> extraBody;

  private OpenAiEmbeddingCreateParams(Builder builder) {
    this.model = builder.model;
    this.input =
        builder.input instanceof List
            ? Collections.unmodifiableList(new ArrayList<>((List<?>) builder.input))
            : builder.input;
    this.dimensions = builder.dimensions;
    this.encodingFormat = builder.encodingFormat;
    this.extraBody =
        builder.extraBody == null
            ? null
            : Collections.unmodifiableMap(new LinkedHashMap<>(builder.extraBody));
  }

  public static Builder builder() {
    return new Builder();
  }

  public String getModel() {
    return model;
  }

  /** String or unmodifiable List<String>, as supplied. */
  public Object getInput() {
    return input;
  }

  public Integer getDimensions() {
    return dimensions;
  }

  public String getEncodingFormat() {
    return encodingFormat;
  }

  public Map<String, Object> getExtraBody() {
    return extraBody;
  }

  public static final class Builder {
    private String model;
    private Object input;
    private Integer dimensions;
    private String encodingFormat;
    private Map<String, Object> extraBody;

    private Builder() {}

    public Builder model(String model) {
      this.model = model;
      return this;
    }

    public Builder input(String input) {
      this.input = input;
      return this;
    }

    public Builder input(List<String> input) {
      this.input = input;
      return this;
    }

    public Builder dimensions(int dimensions) {
      this.dimensions = dimensions;
      return this;
    }

    /** {@code float} (server default) or {@code base64}; other values fail in {@link #build()}. */
    public Builder encodingFormat(String encodingFormat) {
      this.encodingFormat = encodingFormat;
      return this;
    }

    public Builder extraBody(Map<String, Object> extraBody) {
      this.extraBody = extraBody;
      return this;
    }

    public OpenAiEmbeddingCreateParams build() {
      if (model == null || model.trim().isEmpty()) {
        throw new IllegalArgumentException("model is required");
      }
      if (input == null) {
        throw new IllegalArgumentException("input is required");
      }
      if (input instanceof String) {
        if (((String) input).trim().isEmpty()) {
          throw new IllegalArgumentException("input must not be blank");
        }
      } else {
        List<?> list = (List<?>) input;
        if (list.isEmpty()) {
          throw new IllegalArgumentException("input must not be an empty list");
        }
        for (Object item : list) {
          if (item == null) {
            throw new IllegalArgumentException("input list must not contain null elements");
          }
        }
      }
      if (dimensions != null && dimensions <= 0) {
        throw new IllegalArgumentException("dimensions must be positive");
      }
      if (encodingFormat != null
          && !"float".equals(encodingFormat)
          && !"base64".equals(encodingFormat)) {
        throw new IllegalArgumentException("encodingFormat must be float or base64");
      }
      return new OpenAiEmbeddingCreateParams(this);
    }
  }
}
