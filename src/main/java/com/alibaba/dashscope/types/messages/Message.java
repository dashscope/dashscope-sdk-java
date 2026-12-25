// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.messages;

import com.alibaba.dashscope.types.multimodal.ContentPart;
import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** One chat message. Static factories stand in for Python's module-level constructors. */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonAutoDetect(
    fieldVisibility = JsonAutoDetect.Visibility.ANY,
    getterVisibility = JsonAutoDetect.Visibility.NONE,
    isGetterVisibility = JsonAutoDetect.Visibility.NONE)
public final class Message {
  @JsonProperty("role")
  private final String role;

  @JsonProperty("content")
  private final Object content;

  @JsonIgnore private final List<ContentPart> contentParts;

  @JsonProperty("name")
  private final String name;

  @JsonProperty("tool_calls")
  private final List<ToolCall> toolCalls;

  @JsonProperty("tool_call_id")
  private final String toolCallId;

  /** Retained for source compatibility with the original 3.0 message constructor. */
  public Message(String role, String content, String name, List<ToolCall> toolCalls) {
    this(role, content, name, toolCalls, null);
  }

  public Message(
      String role, String content, String name, List<ToolCall> toolCalls, String toolCallId) {
    this.role = role;
    this.content = content;
    this.contentParts = null;
    this.name = name;
    this.toolCalls = toolCalls;
    this.toolCallId = toolCallId;
  }

  private Message(
      String role,
      List<ContentPart> content,
      String name,
      List<ToolCall> toolCalls,
      String toolCallId) {
    this.role = role;
    this.contentParts =
        content == null ? null : Collections.unmodifiableList(new ArrayList<>(content));
    this.content = this.contentParts;
    this.name = name;
    this.toolCalls = toolCalls;
    this.toolCallId = toolCallId;
  }

  public static Message of(String role, String content) {
    return new Message(role, content, null, null, null);
  }

  public static Message ofParts(String role, List<ContentPart> content) {
    return new Message(role, content, null, null, null);
  }

  public static Message user(String content) {
    return new Message("user", content, null, null, null);
  }

  public static Message userParts(List<ContentPart> content) {
    return ofParts("user", content);
  }

  public static Message system(String content) {
    return new Message("system", content, null, null, null);
  }

  public static Message systemParts(List<ContentPart> content) {
    return ofParts("system", content);
  }

  public static Message assistant(String content) {
    return new Message("assistant", content, null, null, null);
  }

  public static Message assistantParts(List<ContentPart> content) {
    return ofParts("assistant", content);
  }

  public static Message assistant(String content, List<ToolCall> toolCalls) {
    return new Message("assistant", content, null, toolCalls, null);
  }

  /** Legacy name-only tool result form. Prefer {@link #tool(String, String, String)}. */
  public static Message tool(String content, String name) {
    return new Message("tool", content, name, null, null);
  }

  /** Tool result associated with the model-issued {@code tool_call_id}. */
  public static Message tool(String content, String name, String toolCallId) {
    return new Message("tool", content, name, null, toolCallId);
  }

  public String getRole() {
    return role;
  }

  /** Plain-text content, or null when this message carries content parts. */
  public String getContent() {
    return content instanceof String ? (String) content : null;
  }

  /** Multimodal content parts, or null when this message carries plain-text content. */
  public List<ContentPart> getContentParts() {
    return contentParts;
  }

  public String getName() {
    return name;
  }

  public List<ToolCall> getToolCalls() {
    return toolCalls;
  }

  public String getToolCallId() {
    return toolCallId;
  }
}
