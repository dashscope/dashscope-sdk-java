// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.resource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.applications.agentstudio.param.InboxPatchParam;
import com.alibaba.dashscope.transport.AgentStudioTransport;
import com.google.gson.JsonObject;
import java.util.Collections;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import org.junit.jupiter.api.Test;

/** Steering inbox param body shape and argument validation. */
class SessionInboxTest {

  private static JsonObject textBlock(String text) {
    JsonObject block = new JsonObject();
    block.addProperty("type", "text");
    block.addProperty("text", text);
    return block;
  }

  @Test
  void editBodyCarriesContentAndVersionOnly() {
    InboxPatchParam param =
        InboxPatchParam.builder()
            .content(Collections.singletonList(textBlock("hi")))
            .expectedVersion(3)
            .build();
    String body = param.getHttpBody().toString();
    assertEquals(
        "{\"content\":[{\"type\":\"text\",\"text\":\"hi\"}],\"expected_version\":3}", body);
  }

  @Test
  void missingIdsAreRejectedBeforeTransport() {
    SessionInbox inbox = new SessionInbox((AgentStudioTransport) null);
    assertValidation(inbox.listAsync(null));
    assertValidation(inbox.steerAsync("sess", null));
    assertValidation(
        inbox.editAsync(null, "event-1", Collections.singletonList(textBlock("hi")), 1));
    assertValidation(inbox.cancelAsync("sess", ""));
    assertValidation(inbox.editAsync("sess", "event-1", null, 1));
    assertValidation(
        inbox.editAsync("sess", "event-1", Collections.singletonList(textBlock("hi")), null));
    assertValidation(
        inbox.editAsync("sess", "event-1", Collections.singletonList(textBlock("hi")), -1));
  }

  private static void assertValidation(CompletableFuture<?> future) {
    ExecutionException ex = assertThrows(ExecutionException.class, future::get);
    assertTrue(ex.getCause() instanceof IllegalArgumentException, ex.toString());
  }
}
