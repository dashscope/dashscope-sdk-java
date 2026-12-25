// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.openai;

import com.alibaba.dashscope.types.common.ResponseBase;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.List;

/**
 * OpenAI-compatible image generation answer: {@code created} plus {@code data[].url} or {@code
 * data[].b64_json}. Usage carries both family shapes (qwen-image-3.0 metering fields and
 * qwen-image-2.1 image_count/width/height); unrelated fields stay null. Result URLs expire after 24
 * hours.
 */
public final class OpenAiImageResponse extends ResponseBase {
  @JsonProperty("created")
  private Long created;

  @JsonProperty("data")
  private List<Item> data;

  @JsonProperty("usage")
  private Usage usage;

  public Long getCreated() {
    return created;
  }

  public List<Item> getData() {
    return data;
  }

  public Usage getUsage() {
    return usage;
  }

  /** Non-null result URLs in order; empty when the answer carries only b64_json data. */
  public List<String> getImageUrls() {
    List<String> urls = new ArrayList<>();
    if (data != null) {
      for (Item item : data) {
        if (item.getUrl() != null) {
          urls.add(item.getUrl());
        }
      }
    }
    return urls;
  }

  /** One generated image: url (response_format=url) or b64_json (no data: prefix). */
  public static final class Item {
    @JsonProperty("url")
    private String url;

    @JsonProperty("b64_json")
    private String b64Json;

    public String getUrl() {
      return url;
    }

    public String getB64Json() {
      return b64Json;
    }
  }

  /** Metering info; fields are family-specific and nullable. */
  public static final class Usage {
    @JsonProperty("output_width")
    private Integer outputWidth;

    @JsonProperty("output_height")
    private Integer outputHeight;

    @JsonProperty("input_image_count")
    private Integer inputImageCount;

    @JsonProperty("input_image_type")
    private String inputImageType;

    @JsonProperty("output_image_count")
    private Integer outputImageCount;

    @JsonProperty("output_image_type")
    private String outputImageType;

    @JsonProperty("image_count")
    private Integer imageCount;

    @JsonProperty("width")
    private Integer width;

    @JsonProperty("height")
    private Integer height;

    public Integer getOutputWidth() {
      return outputWidth;
    }

    public Integer getOutputHeight() {
      return outputHeight;
    }

    public Integer getInputImageCount() {
      return inputImageCount;
    }

    public String getInputImageType() {
      return inputImageType;
    }

    public Integer getOutputImageCount() {
      return outputImageCount;
    }

    public String getOutputImageType() {
      return outputImageType;
    }

    public Integer getImageCount() {
      return imageCount;
    }

    public Integer getWidth() {
      return width;
    }

    public Integer getHeight() {
      return height;
    }
  }
}
