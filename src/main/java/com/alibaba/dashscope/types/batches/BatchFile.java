// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.batches;

import com.alibaba.dashscope.types.common.ResponseBase;
import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;

/** OpenAI-compatible file object (spec §3.1); {@code file_id} is accepted as an id alias. */
public final class BatchFile extends ResponseBase {
  @JsonAlias("file_id")
  private String id;

  private String object;
  private long bytes;

  @JsonProperty("created_at")
  private long createdAt;

  private String filename;
  private String purpose;
  private String status;

  @JsonProperty("status_details")
  private JsonNode statusDetails;

  public String getId() {
    return id;
  }

  /** Convenience alias of {@link #getId()}. */
  public String fileId() {
    return id;
  }

  public String getObject() {
    return object;
  }

  public long getBytes() {
    return bytes;
  }

  public long getCreatedAt() {
    return createdAt;
  }

  public String getFilename() {
    return filename;
  }

  public String getPurpose() {
    return purpose;
  }

  public String getStatus() {
    return status;
  }

  public JsonNode getStatusDetails() {
    return statusDetails;
  }

  /** Compatible-mode file deletion receipt {@code {id, object, deleted}} (spec §3.3). */
  public static final class FileDeletion extends ResponseBase {
    private String id;
    private String object;
    private boolean deleted;

    public String getId() {
      return id;
    }

    public String getObject() {
      return object;
    }

    public boolean getDeleted() {
      return deleted;
    }
  }
}
