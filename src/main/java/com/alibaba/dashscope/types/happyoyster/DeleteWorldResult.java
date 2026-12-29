// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.happyoyster;

import com.alibaba.dashscope.types.common.ResponseBase;

/** POST /worlds/delete result; already-absent ids return code=0 with deleted=false. */
public final class DeleteWorldResult extends ResponseBase {
  private String encryptedWorldId;
  private Boolean deleted;

  public String getEncryptedWorldId() {
    return encryptedWorldId;
  }

  public Boolean getDeleted() {
    return deleted;
  }
}
