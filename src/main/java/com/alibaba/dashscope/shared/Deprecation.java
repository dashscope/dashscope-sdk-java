// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.shared;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;

/** Process-wide warn-once deprecation notices (spec §2.1/§4.1): one slf4j warn per key. */
public final class Deprecation {
  private static final Map<String, Boolean> WARNED = new ConcurrentHashMap<>();

  private Deprecation() {}

  public static void warnOnce(Logger logger, String key, String message) {
    if (WARNED.putIfAbsent(key, Boolean.TRUE) == null) {
      logger.warn(message);
    }
  }

  /** Test-only hook: clears the warn-once ledger so tests can observe warnings again. */
  public static void resetForTest() {
    WARNED.clear();
  }
}
