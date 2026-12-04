// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.model;

import com.alibaba.dashscope.applications.agentstudio.common.FlattenResultBase;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Map;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * A workspace-scoped memory store: a collection of small text documents that persists across
 * sessions.
 *
 * <p>Stores are attached to sessions via the session {@code resources[]} array and mounted into the
 * session container at {@code /mnt/memory/<name>/}. {@code archivedAt} is set once the store is
 * archived: read-only afterwards, existing session attachments keep working, but new sessions
 * cannot reference it.
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class MemoryStore extends FlattenResultBase {
  @JsonProperty("id")
  private String id;

  @JsonProperty("type")
  private String type;

  @JsonProperty("name")
  private String name;

  @JsonProperty("description")
  private String description;

  @JsonProperty("metadata")
  private Map<String, Object> metadata;

  @JsonProperty("archived_at")
  private String archivedAt;

  @JsonProperty("created_at")
  private String createdAt;

  @JsonProperty("updated_at")
  private String updatedAt;
}
