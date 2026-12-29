// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.deployments;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.alibaba.dashscope.transport.JsonSupport;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

/** A6 PTU pre-flight guard on the merged create body: plan=ptu or non-null extension fields. */
class DeploymentsGuardTest {
  private static ObjectNode body(String json) {
    return (ObjectNode) JsonSupport.readTree(json);
  }

  @Test
  void extensionFieldsRejected() {
    assertEquals(
        "PTU throughput reservation is deferred and is not available in this release",
        assertThrows(
                IllegalArgumentException.class,
                () -> DeploymentsService.rejectPtu(body("{\"ptu_capacity\":2}")))
            .getMessage());
    assertThrows(
        IllegalArgumentException.class,
        () -> DeploymentsService.rejectPtu(body("{\"pre_paid_info\":{\"duration\":1}}")));
    assertThrows(
        IllegalArgumentException.class,
        () -> DeploymentsService.rejectPtu(body("{\"plan\":\"ptu\"}")));
  }

  @Test
  void nullAndAbsentFieldsPass() {
    DeploymentsService.rejectPtu(body("{}"));
    DeploymentsService.rejectPtu(
        body("{\"plan\":\"mu\",\"ptu_capacity\":null,\"pre_paid_info\":null}"));
  }
}
