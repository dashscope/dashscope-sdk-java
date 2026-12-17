// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.resource;

import com.alibaba.dashscope.applications.agentstudio.param.InboxPatchParam;
import com.alibaba.dashscope.applications.agentstudio.protocol.ConnectionOptions;
import com.alibaba.dashscope.transport.AgentStudioTransport;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Waiting-message queue for a session (agentstudio steering inbox).
 *
 * <p>Messages sent while a turn is running wait here ({@code delivery=next_turn}) and remain
 * editable: {@link #steer} guides one into the running turn, {@link #edit} replaces its content,
 * {@link #cancel} withdraws it. The list response returns ordered {@code items} plus the terminal
 * {@code steered} projection; the running turn is addressed implicitly, so no turn identifier is
 * read or written.
 */
public final class SessionInbox {
  private final AgentStudioTransport transport;

  public SessionInbox(String baseUrl, ConnectionOptions connectionOptions, String apiKey) {
    this(AgentStudioTransports.forResource(baseUrl, apiKey, connectionOptions));
  }

  // Internal: mounted mode (AgentStudioClient wiring); not part of the stable surface.
  public SessionInbox(AgentStudioTransport transport) {
    this.transport = transport;
  }

  // ── sync ──

  /** Ordered waiting items plus the terminal {@code steered} projection. */
  public JsonObject list(String sessionId) {
    return AsyncHelper.joinAndUnwrap(listAsync(sessionId));
  }

  /** Guide a waiting message into the running turn; freezes its content. */
  public JsonObject steer(String sessionId, String eventId) {
    return AsyncHelper.joinAndUnwrap(steerAsync(sessionId, eventId));
  }

  /** Replace a waiting message's content; conflicts when versions differ. */
  public JsonObject edit(
      String sessionId, String eventId, List<JsonObject> content, Integer expectedVersion) {
    return AsyncHelper.joinAndUnwrap(editAsync(sessionId, eventId, content, expectedVersion));
  }

  /** Withdraw a waiting message (pending/next_turn only). */
  public JsonObject cancel(String sessionId, String eventId) {
    return AsyncHelper.joinAndUnwrap(cancelAsync(sessionId, eventId));
  }

  // ── async ──

  public CompletableFuture<JsonObject> listAsync(String sessionId) {
    if (sessionId == null || sessionId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("sessionId is required!"));
    }
    return AgentStudioHttp.get(transport, String.format("sessions/%s/inbox", sessionId), null, null)
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, JsonObject.class));
  }

  public CompletableFuture<JsonObject> steerAsync(String sessionId, String eventId) {
    if (sessionId == null || sessionId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("sessionId is required!"));
    }
    if (eventId == null || eventId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("eventId is required!"));
    }
    return AgentStudioHttp.post(
            transport,
            String.format("sessions/%s/inbox/events/%s/steer", sessionId, eventId),
            InboxPatchParam.builder().build())
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, JsonObject.class));
  }

  public CompletableFuture<JsonObject> editAsync(
      String sessionId, String eventId, List<JsonObject> content, Integer expectedVersion) {
    if (sessionId == null || sessionId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("sessionId is required!"));
    }
    if (eventId == null || eventId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("eventId is required!"));
    }
    if (content == null || content.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("content is required!"));
    }
    if (expectedVersion == null || expectedVersion < 0) {
      return AsyncHelper.failedFuture(
          new IllegalArgumentException("expectedVersion is required and must be >= 0"));
    }
    InboxPatchParam param =
        InboxPatchParam.builder().content(content).expectedVersion(expectedVersion).build();
    return AgentStudioHttp.post(
            transport, String.format("sessions/%s/inbox/events/%s", sessionId, eventId), param)
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, JsonObject.class));
  }

  public CompletableFuture<JsonObject> cancelAsync(String sessionId, String eventId) {
    if (sessionId == null || sessionId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("sessionId is required!"));
    }
    if (eventId == null || eventId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("eventId is required!"));
    }
    return AgentStudioHttp.delete(
            transport, String.format("sessions/%s/inbox/events/%s", sessionId, eventId), null, null)
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, JsonObject.class));
  }
}
