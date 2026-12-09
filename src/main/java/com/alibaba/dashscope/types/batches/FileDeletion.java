// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.batches;

import com.alibaba.dashscope.types.common.ResponseBase;

/** Compatible-mode file deletion receipt {@code {id, object, deleted}} (spec §3.3). */
public final class FileDeletion extends ResponseBase {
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
