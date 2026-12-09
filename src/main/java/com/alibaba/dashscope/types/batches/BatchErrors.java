// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.batches;

import java.util.List;

/** Batch error envelope {@code {object, data[]}} (spec §3.3). */
public final class BatchErrors {
  private String object;
  private List<BatchErrorItem> data;

  public String getObject() {
    return object;
  }

  public List<BatchErrorItem> getData() {
    return data;
  }
}
