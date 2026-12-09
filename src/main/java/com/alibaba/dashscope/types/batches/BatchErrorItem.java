// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.batches;

/** One failed input line inside {@link BatchErrors} (spec §3.3). */
public final class BatchErrorItem {
  private String code;
  private String message;
  private String param;
  private Integer line;

  public String getCode() {
    return code;
  }

  public String getMessage() {
    return message;
  }

  public String getParam() {
    return param;
  }

  public Integer getLine() {
    return line;
  }
}
