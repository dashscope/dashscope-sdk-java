// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import com.alibaba.dashscope.types.models.Model;

/**
 * One region's probe outcome for a model: available with its catalog entry, unavailable (absent
 * from that region's catalog), or failed with a {@code "code: message"} error string. Immutable;
 * created by the routers.
 */
public final class RegionModelInfo {
  private final String region;
  private final boolean available;
  private final Model model;
  private final String error;

  RegionModelInfo(String region, boolean available, Model model, String error) {
    this.region = region;
    this.available = available;
    this.model = model;
    this.error = error;
  }

  public String getRegion() {
    return region;
  }

  public boolean isAvailable() {
    return available;
  }

  /** The catalog entry when available, otherwise null. */
  public Model getModel() {
    return model;
  }

  /** {@code "code: message"} when the probe failed, otherwise null. */
  public String getError() {
    return error;
  }
}
