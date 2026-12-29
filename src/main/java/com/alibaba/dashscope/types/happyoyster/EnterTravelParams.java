// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.happyoyster;

/** Adventure enter-travel options; maxExperienceTimeSec accepts 60, 90 or 120. */
public final class EnterTravelParams {
  private final String ticket;
  private final Integer maxExperienceTimeSec;

  private EnterTravelParams(Builder b) {
    this.ticket = b.ticket;
    this.maxExperienceTimeSec = b.maxExperienceTimeSec;
  }

  public static Builder builder() {
    return new Builder();
  }

  public String getTicket() {
    return ticket;
  }

  public Integer getMaxExperienceTimeSec() {
    return maxExperienceTimeSec;
  }

  public static final class Builder {
    private String ticket;
    private Integer maxExperienceTimeSec;

    private Builder() {}

    public Builder ticket(String ticket) {
      this.ticket = ticket;
      return this;
    }

    public Builder maxExperienceTimeSec(Integer maxExperienceTimeSec) {
      this.maxExperienceTimeSec = maxExperienceTimeSec;
      return this;
    }

    public EnterTravelParams build() {
      return new EnterTravelParams(this);
    }
  }
}
