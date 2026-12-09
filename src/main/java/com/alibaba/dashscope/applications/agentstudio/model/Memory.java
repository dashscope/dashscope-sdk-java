// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.model;

import com.alibaba.dashscope.applications.agentstudio.common.FlattenResultBase;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * One text document inside a memory store, addressed by {@code path}.
 *
 * <p>{@code content} appears only in retrieve responses and in list responses with {@code
 * view="full"}; create and update never return it. {@code contentSha256} identifies the content
 * revision — pass it back to {@code memories().update()} for optimistic concurrency (a mismatch
 * returns 409 {@code memory_precondition_failed_error}).
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class Memory extends FlattenResultBase {
  @JsonProperty("id")
  private String id;

  @JsonProperty("type")
  private String type;

  @JsonProperty("memory_store_id")
  private String memoryStoreId;

  @JsonProperty("path")
  private String path;

  @JsonProperty("content")
  private String content;

  @JsonProperty("content_sha256")
  private String contentSha256;

  @JsonProperty("content_size_bytes")
  private Long contentSizeBytes;

  @JsonProperty("memory_version_id")
  private String memoryVersionId;

  @JsonProperty("created_at")
  private String createdAt;

  @JsonProperty("updated_at")
  private String updatedAt;
}
