// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Seat totals and remaining credits for one seat type. */
public final class SubscriptionSeatItem {
  @JsonProperty("SeatType")
  private String seatType;

  @JsonProperty("SeatRefreshTime")
  private Long seatRefreshTime;

  @JsonProperty("TotalSeats")
  private Integer totalSeats;

  @JsonProperty("AssignedSeats")
  private Integer assignedSeats;

  @JsonProperty("SeatCredits")
  private Object seatCredits;

  @JsonProperty("SeatRemainingCredits")
  private Object seatRemainingCredits;

  private SubscriptionSeatItem() {}

  public String getSeatType() {
    return seatType;
  }

  public Long getSeatRefreshTime() {
    return seatRefreshTime;
  }

  public Integer getTotalSeats() {
    return totalSeats;
  }

  public Integer getAssignedSeats() {
    return assignedSeats;
  }

  public Object getSeatCredits() {
    return seatCredits;
  }

  public Object getSeatRemainingCredits() {
    return seatRemainingCredits;
  }
}
