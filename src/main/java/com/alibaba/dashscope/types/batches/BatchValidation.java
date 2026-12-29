// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.batches;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Local pre-request validation shared by batches params and services (spec §4). */
public final class BatchValidation {
  private static final Pattern COMPLETION_WINDOW = Pattern.compile("^(\\d+)([hd])$");

  private BatchValidation() {}

  public static String requireId(String id, String name) {
    if (id == null || id.trim().isEmpty()) {
      throw new IllegalArgumentException(name + " must be a non-empty string");
    }
    return id;
  }

  /** {@code ^(\d+)([hd])$}, folded to hours must land in 24..336 inclusive. */
  public static void validateCompletionWindow(String window) {
    if (window == null) {
      throw new IllegalArgumentException("completion_window must be set");
    }
    Matcher m = COMPLETION_WINDOW.matcher(window);
    if (!m.matches()) {
      throw new IllegalArgumentException("completion_window must match ^(\\d+)([hd])$: " + window);
    }
    long hours;
    try {
      hours = Long.parseLong(m.group(1));
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException("completion_window out of range: " + window);
    }
    if ("d".equals(m.group(2))) {
      hours *= 24;
    }
    if (hours < 24 || hours > 336) {
      throw new IllegalArgumentException(
          "completion_window must be between 24h and 336h (14d): " + window);
    }
  }

  /** null passes (caller default); otherwise 1..max inclusive. */
  public static void validateLimit(Integer limit, int max, String name) {
    if (limit != null && (limit < 1 || limit > max)) {
      throw new IllegalArgumentException(name + " must be in 1.." + max + ": " + limit);
    }
  }

  public static String joinCsv(List<String> values, int max, String name) {
    if (values.size() > max) {
      throw new IllegalArgumentException(
          name + " accepts at most " + max + " entries: " + values.size());
    }
    for (String v : values) {
      requireId(v, name + " entry");
    }
    return String.join(",", values);
  }
}
