// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.batches;

/** Per-batch request tally (spec §3.3); absent fields default to 0. */
public final class RequestCounts {
  private int total;
  private int completed;
  private int failed;

  public int getTotal() {
    return total;
  }

  public int getCompleted() {
    return completed;
  }

  public int getFailed() {
    return failed;
  }
}
