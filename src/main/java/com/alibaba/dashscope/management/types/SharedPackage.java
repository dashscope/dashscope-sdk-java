// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.List;

/** One subscription shared package. */
public final class SharedPackage {
  @JsonProperty("InstanceCode")
  private String instanceCode;

  @JsonProperty("EquityList")
  private List<Object> equityList = new ArrayList<>();

  @JsonProperty("Status")
  private String status;

  private SharedPackage() {}

  public String getInstanceCode() {
    return instanceCode;
  }

  public List<Object> getEquityList() {
    return equityList;
  }

  public String getStatus() {
    return status;
  }
}
