// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Aggregated cross-region availability for one model id: every probed region in the order the
 * clients were supplied, each with its {@link RegionModelInfo}. Immutable; created by the routers.
 */
public final class ModelAvailability {
  private final String model;
  private final Map<String, RegionModelInfo> regions;

  ModelAvailability(String model, Map<String, RegionModelInfo> regions) {
    this.model = model;
    this.regions = Collections.unmodifiableMap(new LinkedHashMap<>(regions));
  }

  public String getModel() {
    return model;
  }

  /** Per-region outcomes, insertion-ordered and unmodifiable. */
  public Map<String, RegionModelInfo> getRegions() {
    return regions;
  }

  /** The regions where the model is available, in probe order. */
  public List<String> availableIn() {
    List<String> out = new ArrayList<>();
    for (Map.Entry<String, RegionModelInfo> e : regions.entrySet()) {
      if (e.getValue().isAvailable()) {
        out.add(e.getKey());
      }
    }
    return out;
  }
}
