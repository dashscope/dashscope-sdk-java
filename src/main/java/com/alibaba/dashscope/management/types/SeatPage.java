// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.List;

/** One page of subscription seat details ({@code GetSubscriptionSeatDetails}). */
public final class SeatPage extends OffsetPage<Seat, SeatPage> {
  @JsonProperty("seats")
  private List<Seat> seats = new ArrayList<>();

  private SeatPage() {}

  public List<Seat> getSeats() {
    return seats;
  }

  @Override
  public List<Seat> getItems() {
    return seats;
  }
}
