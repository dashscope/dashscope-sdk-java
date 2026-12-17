// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.shared;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ResourceIdsTest {
  @Test
  void rejectsMissingIds() {
    assertThrows(
        IllegalArgumentException.class, () -> ResourceIds.encodePathId(null, "response_id"));
    assertThrows(IllegalArgumentException.class, () -> ResourceIds.encodePathId("", "response_id"));
    assertThrows(
        IllegalArgumentException.class, () -> ResourceIds.encodePathId(" \t", "response_id"));
  }

  @Test
  void rejectsRelativePathSegments() {
    IllegalArgumentException dot =
        assertThrows(
            IllegalArgumentException.class, () -> ResourceIds.encodePathId(".", "response_id"));
    IllegalArgumentException dotDot =
        assertThrows(
            IllegalArgumentException.class, () -> ResourceIds.encodePathId("..", "response_id"));

    assertTrue(dot.getMessage().contains("response_id"));
    assertTrue(dotDot.getMessage().contains("response_id"));
  }

  @Test
  void acceptsOrdinaryIdsContainingDots() {
    assertEquals("resp_1", ResourceIds.encodePathId("resp_1", "response_id"));
    assertEquals("resp.v1", ResourceIds.encodePathId("resp.v1", "response_id"));
    assertEquals("resp..v1", ResourceIds.encodePathId("resp..v1", "response_id"));
    assertEquals("...", ResourceIds.encodePathId("...", "response_id"));
  }

  @Test
  void encodesReservedCharactersAsOnePathSegment() {
    assertEquals("a%2Fb%20%3F", ResourceIds.encodePathId("a/b ?", "response_id"));
  }
}
