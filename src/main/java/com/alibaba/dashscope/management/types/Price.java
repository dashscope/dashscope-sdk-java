// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A model price entry. Fields vary by provider, so every wire field lands in {@link #getExtras()}
 * instead of being dropped.
 */
public final class Price {
  private final Map<String, Object> extras = new LinkedHashMap<>();

  private Price() {}

  @JsonAnySetter
  private void put(String name, Object value) {
    extras.put(name, value);
  }

  @JsonAnyGetter
  public Map<String, Object> getExtras() {
    return Collections.unmodifiableMap(extras);
  }
}
