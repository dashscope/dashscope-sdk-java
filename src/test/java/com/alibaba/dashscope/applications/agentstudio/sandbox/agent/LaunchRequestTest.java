// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.sandbox.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.alibaba.dashscope.applications.agentstudio.sandbox.template.OfficialImage;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class LaunchRequestTest {
  @Test
  void sandboxIdSendsNoHarnessOrImageSelection() {
    LaunchRequest request =
        LaunchRequest.deepSeek().sandboxId("sbx-123").runtimeBudget(Duration.ofHours(2)).build();

    assertEquals("sbx-123", request.json().path("sandbox_id").asText());
    assertEquals(7200, request.json().path("runtime_budget_seconds").asLong());
    assertFalse(request.json().has("harness_type"));
    assertFalse(request.json().has("image_name"));
  }

  @Test
  void sandboxIdOmitsOfficialImageDefaults() {
    LaunchRequest request =
        LaunchRequest.image(OfficialImage.OPENCLAW).sandboxId("sbx-123").build();

    assertEquals("sbx-123", request.json().path("sandbox_id").asText());
    assertFalse(request.json().has("harness_type"));
    assertFalse(request.json().has("image_name"));
  }

  @Test
  void sandboxIdRejectsTemplateAndImageSelection() {
    assertThrows(
        IllegalArgumentException.class,
        () -> LaunchRequest.openClaw().sandboxId("sbx-123").templateId("tpl").build());
    assertThrows(
        IllegalArgumentException.class,
        () -> LaunchRequest.deepSeek().sandboxId("sbx-123").imageName("dsh").build());
    assertThrows(
        IllegalArgumentException.class,
        () -> LaunchRequest.deepSeek().sandboxId("sbx-123").imageUrl("registry/dsh:v1").build());
    assertThrows(
        IllegalArgumentException.class,
        () -> LaunchRequest.openClaw().sandboxId("sbx-123").templateName("demo").build());
    assertThrows(
        IllegalArgumentException.class,
        () -> LaunchRequest.deepSeek().sandboxId("sbx-123").compute(1, 2048).build());
  }

  @Test
  void sandboxIdIsRequired() {
    assertThrows(
        IllegalArgumentException.class, () -> LaunchRequest.deepSeek().sandboxId(" ").build());
  }

  @Test
  void newInstancesKeepTheFactorySelection() {
    LaunchRequest request = LaunchRequest.image(OfficialImage.OPENCLAW).build();

    assertEquals("openclaw", request.json().path("harness_type").asText());
    assertEquals("openclaw", request.json().path("image_name").asText());
    assertFalse(request.json().has("sandbox_id"));
  }
}
