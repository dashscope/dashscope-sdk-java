// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.responses;

import java.util.List;

/**
 * Create-request params for the Responses API (spec §2.5). No {@code stream} field — {@code
 * createStreaming} forces {@code stream=true} internally.
 *
 * <p>Input wire contract (§2.5): {@code input} is a plain string or a list of items. Item {@code
 * role} values: user / assistant / system / developer; content block types include input_text /
 * output_text / input_image / input_file. A {@code prompt_cache_breakpoint} block marks an explicit
 * cache boundary; reasoning items may carry {@code encrypted_content} back verbatim; {@code
 * function_call_output} items must immediately follow their matching {@code function_call} (same
 * call_id) and their {@code output} may be a multimodal block list.
 *
 * <p>{@code input} is a String or a List of items. List elements, {@code tools} elements, {@code
 * toolChoice} and the config objects accept Map, JsonNode or typed POJOs ({@code toolChoice} also
 * accepts a plain String) — all serialized through one mapper. Unknown fields in map items pass
 * through untouched. Only the fields listed here are sent; there is no extra-params channel.
 */
public final class ResponseCreateParams {
  private final String model;
  private final Object input;
  private final String instructions;
  private final String previousResponseId;
  private final String conversation;
  private final Boolean store;
  private final List<Object> tools;
  private final Object toolChoice;
  private final Boolean parallelToolCalls;
  private final Double temperature;
  private final Double topP;
  private final Integer maxOutputTokens;
  private final Object reasoning;
  private final Object promptCacheOptions;
  private final Object ocrOptions;
  private final Object text;
  private final Boolean enableThinking;
  private final Boolean sessionCache;

  private ResponseCreateParams(Builder b) {
    this.model = b.model;
    this.input = b.input;
    this.instructions = b.instructions;
    this.previousResponseId = b.previousResponseId;
    this.conversation = b.conversation;
    this.store = b.store;
    this.tools = b.tools;
    this.toolChoice = b.toolChoice;
    this.parallelToolCalls = b.parallelToolCalls;
    this.temperature = b.temperature;
    this.topP = b.topP;
    this.maxOutputTokens = b.maxOutputTokens;
    this.reasoning = b.reasoning;
    this.promptCacheOptions = b.promptCacheOptions;
    this.ocrOptions = b.ocrOptions;
    this.text = b.text;
    this.enableThinking = b.enableThinking;
    this.sessionCache = b.sessionCache;
  }

  public static Builder builder() {
    return new Builder();
  }

  public String getModel() {
    return model;
  }

  public Object getInput() {
    return input;
  }

  public String getInstructions() {
    return instructions;
  }

  public String getPreviousResponseId() {
    return previousResponseId;
  }

  public String getConversation() {
    return conversation;
  }

  public Boolean getStore() {
    return store;
  }

  public List<Object> getTools() {
    return tools;
  }

  public Object getToolChoice() {
    return toolChoice;
  }

  public Boolean getParallelToolCalls() {
    return parallelToolCalls;
  }

  public Double getTemperature() {
    return temperature;
  }

  public Double getTopP() {
    return topP;
  }

  public Integer getMaxOutputTokens() {
    return maxOutputTokens;
  }

  public Object getReasoning() {
    return reasoning;
  }

  public Object getPromptCacheOptions() {
    return promptCacheOptions;
  }

  public Object getOcrOptions() {
    return ocrOptions;
  }

  public Object getText() {
    return text;
  }

  /** Deprecated on the Responses API; use {@code reasoning.effort} instead. Still sent as-is. */
  public Boolean getEnableThinking() {
    return enableThinking;
  }

  /** Header-only switch (x-dashscope-session-cache); never part of the request body. */
  public Boolean getSessionCache() {
    return sessionCache;
  }

  public static final class Builder {
    private String model;
    private Object input;
    private String instructions;
    private String previousResponseId;
    private String conversation;
    private Boolean store;
    private List<Object> tools;
    private Object toolChoice;
    private Boolean parallelToolCalls;
    private Double temperature;
    private Double topP;
    private Integer maxOutputTokens;
    private Object reasoning;
    private Object promptCacheOptions;
    private Object ocrOptions;
    private Object text;
    private Boolean enableThinking;
    private Boolean sessionCache;

    public Builder model(String model) {
      this.model = model;
      return this;
    }

    public Builder input(Object input) {
      this.input = input;
      return this;
    }

    public Builder instructions(String instructions) {
      this.instructions = instructions;
      return this;
    }

    public Builder previousResponseId(String previousResponseId) {
      this.previousResponseId = previousResponseId;
      return this;
    }

    public Builder conversation(String conversation) {
      this.conversation = conversation;
      return this;
    }

    public Builder store(Boolean store) {
      this.store = store;
      return this;
    }

    public Builder tools(List<Object> tools) {
      this.tools = tools;
      return this;
    }

    public Builder toolChoice(Object toolChoice) {
      this.toolChoice = toolChoice;
      return this;
    }

    public Builder parallelToolCalls(Boolean parallelToolCalls) {
      this.parallelToolCalls = parallelToolCalls;
      return this;
    }

    public Builder temperature(Double temperature) {
      this.temperature = temperature;
      return this;
    }

    public Builder topP(Double topP) {
      this.topP = topP;
      return this;
    }

    public Builder maxOutputTokens(Integer maxOutputTokens) {
      this.maxOutputTokens = maxOutputTokens;
      return this;
    }

    public Builder reasoning(Object reasoning) {
      this.reasoning = reasoning;
      return this;
    }

    public Builder promptCacheOptions(Object promptCacheOptions) {
      this.promptCacheOptions = promptCacheOptions;
      return this;
    }

    public Builder ocrOptions(Object ocrOptions) {
      this.ocrOptions = ocrOptions;
      return this;
    }

    public Builder text(Object text) {
      this.text = text;
      return this;
    }

    public Builder enableThinking(Boolean enableThinking) {
      this.enableThinking = enableThinking;
      return this;
    }

    public Builder sessionCache(Boolean sessionCache) {
      this.sessionCache = sessionCache;
      return this;
    }

    public ResponseCreateParams build() {
      return new ResponseCreateParams(this);
    }
  }
}
