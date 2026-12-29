// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.responses;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Built-in tool usage counters; an empty object is valid (no tools ran). */
public final class ToolUsage {
  @JsonProperty("web_search")
  private Count webSearch;

  @JsonProperty("code_interpreter")
  private Count codeInterpreter;

  @JsonProperty("web_extractor")
  private Count webExtractor;

  @JsonProperty("image_search")
  private Count imageSearch;

  @JsonProperty("web_search_image")
  private Count webSearchImage;

  @JsonProperty("pdf_page_parser")
  private Count pdfPageParser;

  @JsonIgnore private final Map<String, Object> extra = new LinkedHashMap<>();

  public Count getWebSearch() {
    return webSearch;
  }

  public Count getCodeInterpreter() {
    return codeInterpreter;
  }

  public Count getWebExtractor() {
    return webExtractor;
  }

  public Count getImageSearch() {
    return imageSearch;
  }

  public Count getWebSearchImage() {
    return webSearchImage;
  }

  public Count getPdfPageParser() {
    return pdfPageParser;
  }

  @JsonIgnore
  public Map<String, Object> getExtra() {
    return Collections.unmodifiableMap(extra);
  }

  @JsonAnySetter
  public void putExtra(String key, Object value) {
    extra.put(key, value);
  }

  /**
   * Per-tool invocation counters; count is optional (nullable) while num_requests defaults to 0.
   */
  public static final class Count {
    @JsonProperty("num_requests")
    private long numRequests;

    private Long count;

    @JsonIgnore private final Map<String, Object> extra = new LinkedHashMap<>();

    public long getNumRequests() {
      return numRequests;
    }

    public Long getCount() {
      return count;
    }

    @JsonIgnore
    public Map<String, Object> getExtra() {
      return Collections.unmodifiableMap(extra);
    }

    @JsonAnySetter
    public void putExtra(String key, Object value) {
      extra.put(key, value);
    }
  }
}
