// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.openai;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Parameters for the OpenAI-compatible image generation endpoint ({@code
 * openai().images().generate}); synchronous only. Official keys: model / prompt / size / n /
 * response_format. Bailian extension keys share the top level: image (string or array; absent =
 * text-to-image, present = image-to-image), negative_prompt, seed, prompt_extend,
 * prompt_extend_mode, enable_thinking, watermark. Size uses the letter x (1024x1024); a star
 * separator is normalized for migration convenience. Image inputs are public URLs or Base64 data
 * URLs only — no oss:// resolution on this route.
 */
public final class OpenAiImageGenerateParams {
  private final String model;
  private final String prompt;
  private final String size;
  private final Integer n;
  private final String responseFormat;
  private final Object image;
  private final String negativePrompt;
  private final Integer seed;
  private final Boolean promptExtend;
  private final String promptExtendMode;
  private final Boolean enableThinking;
  private final Boolean watermark;
  private final Map<String, Object> extraBody;

  private OpenAiImageGenerateParams(Builder builder) {
    this.model = builder.model;
    this.prompt = builder.prompt;
    this.size = builder.size == null ? null : builder.size.replace('*', 'x');
    this.n = builder.n;
    this.responseFormat = builder.responseFormat;
    this.image =
        builder.image instanceof List
            ? Collections.unmodifiableList(new ArrayList<>((List<?>) builder.image))
            : builder.image;
    this.negativePrompt = builder.negativePrompt;
    this.seed = builder.seed;
    this.promptExtend = builder.promptExtend;
    this.promptExtendMode = builder.promptExtendMode;
    this.enableThinking = builder.enableThinking;
    this.watermark = builder.watermark;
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

  public String getPrompt() {
    return prompt;
  }

  /** Normalized size (star separator replaced by x), or null. */
  public String getSize() {
    return size;
  }

  public Integer getN() {
    return n;
  }

  public String getResponseFormat() {
    return responseFormat;
  }

  /** String or unmodifiable List<String>, as supplied; null for text-to-image. */
  public Object getImage() {
    return image;
  }

  public String getNegativePrompt() {
    return negativePrompt;
  }

  public Integer getSeed() {
    return seed;
  }

  public Boolean getPromptExtend() {
    return promptExtend;
  }

  public String getPromptExtendMode() {
    return promptExtendMode;
  }

  public Boolean getEnableThinking() {
    return enableThinking;
  }

  public Boolean getWatermark() {
    return watermark;
  }

  public Map<String, Object> getExtraBody() {
    return extraBody;
  }

  public static final class Builder {
    private String model;
    private String prompt;
    private String size;
    private Integer n;
    private String responseFormat;
    private Object image;
    private String negativePrompt;
    private Integer seed;
    private Boolean promptExtend;
    private String promptExtendMode;
    private Boolean enableThinking;
    private Boolean watermark;
    private Map<String, Object> extraBody;

    private Builder() {}

    public Builder model(String model) {
      this.model = model;
      return this;
    }

    public Builder prompt(String prompt) {
      this.prompt = prompt;
      return this;
    }

    public Builder size(String size) {
      this.size = size;
      return this;
    }

    public Builder n(int n) {
      this.n = n;
      return this;
    }

    public Builder responseFormat(String responseFormat) {
      this.responseFormat = responseFormat;
      return this;
    }

    public Builder image(String image) {
      this.image = image;
      return this;
    }

    public Builder image(List<String> image) {
      this.image = image;
      return this;
    }

    public Builder negativePrompt(String negativePrompt) {
      this.negativePrompt = negativePrompt;
      return this;
    }

    public Builder seed(int seed) {
      this.seed = seed;
      return this;
    }

    public Builder promptExtend(boolean promptExtend) {
      this.promptExtend = promptExtend;
      return this;
    }

    public Builder promptExtendMode(String promptExtendMode) {
      this.promptExtendMode = promptExtendMode;
      return this;
    }

    public Builder enableThinking(boolean enableThinking) {
      this.enableThinking = enableThinking;
      return this;
    }

    public Builder watermark(boolean watermark) {
      this.watermark = watermark;
      return this;
    }

    public Builder extraBody(Map<String, Object> extraBody) {
      this.extraBody = extraBody;
      return this;
    }

    public OpenAiImageGenerateParams build() {
      if (model == null || model.trim().isEmpty()) {
        throw new IllegalArgumentException("model is required");
      }
      if (prompt == null || prompt.trim().isEmpty()) {
        throw new IllegalArgumentException("prompt is required");
      }
      if (n != null && (n < 1 || n > 6)) {
        throw new IllegalArgumentException("n must be in 1..6");
      }
      if (seed != null && (seed < 0 || seed > 2147483647)) {
        throw new IllegalArgumentException("seed must be in 0..2147483647");
      }
      if (negativePrompt != null && !model.startsWith("qwen-image-3.0")) {
        throw new IllegalArgumentException(
            "negativePrompt is only supported by qwen-image-3.0 models");
      }
      int imageCount = 0;
      if (image != null) {
        if (image instanceof String) {
          if (((String) image).trim().isEmpty()) {
            throw new IllegalArgumentException("image must not be blank");
          }
          imageCount = 1;
        } else {
          List<?> list = (List<?>) image;
          if (list.isEmpty()) {
            throw new IllegalArgumentException("image must not be an empty list");
          }
          for (Object item : list) {
            if (!(item instanceof String) || ((String) item).trim().isEmpty()) {
              throw new IllegalArgumentException("image list elements must be non-blank strings");
            }
          }
          imageCount = list.size();
        }
        if (model.startsWith("qwen-image-3.0") && imageCount > 3) {
          throw new IllegalArgumentException("qwen-image-3.0 models accept at most 3 input images");
        }
        if (model.startsWith("qwen-image-2.1") && imageCount > 10) {
          throw new IllegalArgumentException(
              "qwen-image-2.1 models accept at most 10 input images");
        }
        if ("agent".equals(promptExtendMode)) {
          throw new IllegalArgumentException(
              "prompt_extend_mode=agent is text-to-image only; remove image or use direct");
        }
      }
      return new OpenAiImageGenerateParams(this);
    }
  }
}
