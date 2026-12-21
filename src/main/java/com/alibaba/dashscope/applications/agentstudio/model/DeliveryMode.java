// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.model;

import java.util.Locale;

/** How a message sent while a turn is running is delivered. */
public enum DeliveryMode {
  /** Queue the message and dispatch it once the current turn closes. */
  NEXT_TURN,

  /** Inject the message into the current logical turn at a safe point. */
  STEER;

  /** Lowercase wire value. */
  public String wire() {
    return name().toLowerCase(Locale.ROOT);
  }
}
