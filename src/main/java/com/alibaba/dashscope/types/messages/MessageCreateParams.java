// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.messages;

import java.util.List;

/**
 * Create-request params for the Anthropic Messages API (spec §4). No {@code stream} field — {@code
 * createStreaming} forces {@code stream=true} internally.
 *
 * <p>{@code system} is a String, a JsonNode or a List of blocks. {@code tools} elements, {@code
 * toolChoice}, {@code thinking}, {@code outputConfig} and {@code cacheControl} accept Map, JsonNode
 * or typed POJOs ({@code toolChoice} also accepts a plain String) — all serialized through one
 * mapper. Only the fields listed here are sent; there is no extra-params channel.
 */
public final class MessageCreateParams {
  private final String model;
  private final Integer maxTokens;
  private final List<Object> messages;
  private final Object system;
  private final List<Object> tools;
  private final Object toolChoice;
  private final Double temperature;
  private final Double topP;
  private final Integer topK;
  private final List<String> stopSequences;
  private final Object thinking;
  private final Object outputConfig;
  private final Object cacheControl;

  private MessageCreateParams(Builder b) {
    this.model = b.model;
    this.maxTokens = b.maxTokens;
    this.messages = b.messages;
    this.system = b.system;
    this.tools = b.tools;
    this.toolChoice = b.toolChoice;
    this.temperature = b.temperature;
    this.topP = b.topP;
    this.topK = b.topK;
    this.stopSequences = b.stopSequences;
    this.thinking = b.thinking;
    this.outputConfig = b.outputConfig;
    this.cacheControl = b.cacheControl;
  }

  public static Builder builder() {
    return new Builder();
  }

  /**
   * Field-by-field copy into a fresh builder (convenience for callers; the service forces stream
   * via {@code buildBody(params, true)}).
   */
  public Builder toBuilder() {
    return new Builder()
        .model(model)
        .maxTokens(maxTokens)
        .messages(messages)
        .system(system)
        .tools(tools)
        .toolChoice(toolChoice)
        .temperature(temperature)
        .topP(topP)
        .topK(topK)
        .stopSequences(stopSequences)
        .thinking(thinking)
        .outputConfig(outputConfig)
        .cacheControl(cacheControl);
  }

  public String getModel() {
    return model;
  }

  public Integer getMaxTokens() {
    return maxTokens;
  }

  public List<Object> getMessages() {
    return messages;
  }

  public Object getSystem() {
    return system;
  }

  public List<Object> getTools() {
    return tools;
  }

  public Object getToolChoice() {
    return toolChoice;
  }

  public Double getTemperature() {
    return temperature;
  }

  public Double getTopP() {
    return topP;
  }

  public Integer getTopK() {
    return topK;
  }

  public List<String> getStopSequences() {
    return stopSequences;
  }

  public Object getThinking() {
    return thinking;
  }

  public Object getOutputConfig() {
    return outputConfig;
  }

  public Object getCacheControl() {
    return cacheControl;
  }

  public static final class Builder {
    private String model;
    private Integer maxTokens;
    private List<Object> messages;
    private Object system;
    private List<Object> tools;
    private Object toolChoice;
    private Double temperature;
    private Double topP;
    private Integer topK;
    private List<String> stopSequences;
    private Object thinking;
    private Object outputConfig;
    private Object cacheControl;

    public Builder model(String model) {
      this.model = model;
      return this;
    }

    public Builder maxTokens(Integer maxTokens) {
      this.maxTokens = maxTokens;
      return this;
    }

    public Builder messages(List<Object> messages) {
      this.messages = messages;
      return this;
    }

    public Builder system(Object system) {
      this.system = system;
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

    public Builder temperature(Double temperature) {
      this.temperature = temperature;
      return this;
    }

    public Builder topP(Double topP) {
      this.topP = topP;
      return this;
    }

    public Builder topK(Integer topK) {
      this.topK = topK;
      return this;
    }

    public Builder stopSequences(List<String> stopSequences) {
      this.stopSequences = stopSequences;
      return this;
    }

    public Builder thinking(Object thinking) {
      this.thinking = thinking;
      return this;
    }

    public Builder outputConfig(Object outputConfig) {
      this.outputConfig = outputConfig;
      return this;
    }

    public Builder cacheControl(Object cacheControl) {
      this.cacheControl = cacheControl;
      return this;
    }

    public MessageCreateParams build() {
      return new MessageCreateParams(this);
    }
  }
}
