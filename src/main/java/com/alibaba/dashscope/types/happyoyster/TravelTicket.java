// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.happyoyster;

import com.alibaba.dashscope.types.common.ResponseBase;

/** One-time travel credential; exchanging it does not create a Travel. */
public final class TravelTicket extends ResponseBase {
  private String ticket;
  private Integer expiresIn;
  private String encryptedWorldId;

  public String getTicket() {
    return ticket;
  }

  public Integer getExpiresIn() {
    return expiresIn;
  }

  public String getEncryptedWorldId() {
    return encryptedWorldId;
  }
}
