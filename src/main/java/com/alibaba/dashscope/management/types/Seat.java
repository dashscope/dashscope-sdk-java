// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.List;

/** One subscription seat detail row. */
public final class Seat {
  @JsonProperty("InstanceCode")
  private String instanceCode;

  @JsonProperty("EquityList")
  private List<Object> equityList = new ArrayList<>();

  @JsonProperty("EndTime")
  private Object endTime;

  @JsonProperty("SeatId")
  private String seatId;

  @JsonProperty("SpecType")
  private String specType;

  @JsonProperty("StartTime")
  private Object startTime;

  @JsonProperty("AssignedStatus")
  private String assignedStatus;

  @JsonProperty("AccountId")
  private String accountId;

  @JsonProperty("AccountName")
  private String accountName;

  @JsonProperty("AccountEmail")
  private String accountEmail;

  @JsonProperty("Status")
  private String status;

  private Seat() {}

  public String getInstanceCode() {
    return instanceCode;
  }

  public List<Object> getEquityList() {
    return equityList;
  }

  public Object getEndTime() {
    return endTime;
  }

  public String getSeatId() {
    return seatId;
  }

  public String getSpecType() {
    return specType;
  }

  public Object getStartTime() {
    return startTime;
  }

  public String getAssignedStatus() {
    return assignedStatus;
  }

  public String getAccountId() {
    return accountId;
  }

  public String getAccountName() {
    return accountName;
  }

  public String getAccountEmail() {
    return accountEmail;
  }

  public String getStatus() {
    return status;
  }
}
