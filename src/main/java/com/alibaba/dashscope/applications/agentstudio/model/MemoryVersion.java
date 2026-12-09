// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.model;

import com.alibaba.dashscope.applications.agentstudio.common.FlattenResultBase;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * Immutable snapshot produced by every memory mutation; versions are returned newest-first.
 *
 * <p>{@code operation} is {@code created}, {@code modified} or {@code deleted}. After {@code
 * redact()}, {@code path}, {@code content}, {@code contentSha256} and {@code contentSizeBytes} are
 * cleared; the audit trail is preserved.
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class MemoryVersion extends FlattenResultBase {
  @JsonProperty("id")
  private String id;

  @JsonProperty("type")
  private String type;

  @JsonProperty("memory_store_id")
  private String memoryStoreId;

  @JsonProperty("memory_id")
  private String memoryId;

  @JsonProperty("operation")
  private String operation;

  @JsonProperty("path")
  private String path;

  @JsonProperty("content")
  private String content;

  @JsonProperty("content_sha256")
  private String contentSha256;

  @JsonProperty("content_size_bytes")
  private Long contentSizeBytes;

  @JsonProperty("created_at")
  private String createdAt;

  @JsonProperty("redacted_at")
  private String redactedAt;
}
