// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.resource;

import com.alibaba.dashscope.applications.agentstudio.model.AgentStudioDeletionStatus;
import com.alibaba.dashscope.applications.agentstudio.model.Session;
import com.alibaba.dashscope.applications.agentstudio.pagination.CursorPage;
import com.alibaba.dashscope.applications.agentstudio.param.SessionCreateParam;
import com.alibaba.dashscope.applications.agentstudio.param.SessionListParam;
import com.alibaba.dashscope.applications.agentstudio.param.SessionUpdateParam;
import com.alibaba.dashscope.applications.agentstudio.protocol.ConnectionOptions;
import com.alibaba.dashscope.transport.AgentStudioTransport;
import com.google.gson.reflect.TypeToken;
import java.lang.reflect.Type;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

public final class Sessions {
  private final AgentStudioTransport transport;
  private final SessionEvents events;
  private final SessionResources resources;
  private final SessionThreads threads;
  private final SessionInbox inbox;

  public Sessions(String baseUrl, ConnectionOptions connectionOptions, String apiKey) {
    this(
        AgentStudioTransports.forResource(baseUrl, apiKey, connectionOptions),
        baseUrl == null || baseUrl.isEmpty());
  }

  // Internal: mounted mode (AgentStudioClient wiring); not part of the stable surface.
  public Sessions(AgentStudioTransport transport) {
    this(transport, false);
  }

  private Sessions(AgentStudioTransport transport, boolean defaultStreamRoot) {
    this.transport = transport;
    this.events = new SessionEvents(transport, defaultStreamRoot);
    this.resources = new SessionResources(transport);
    this.threads = new SessionThreads(transport);
    this.inbox = new SessionInbox(transport);
  }

  public SessionEvents events() {
    return events;
  }

  public SessionResources resources() {
    return resources;
  }

  public SessionThreads threads() {
    return threads;
  }

  public SessionInbox inbox() {
    return inbox;
  }

  public Session create(SessionCreateParam param) {
    return AsyncHelper.joinAndUnwrap(createAsync(param));
  }

  public Session retrieve(String sessionId) {
    return retrieve(sessionId, null, null);
  }

  public Session retrieve(String sessionId, String apiKey, Map<String, String> headers) {
    return AsyncHelper.joinAndUnwrap(retrieveAsync(sessionId, apiKey, headers));
  }

  public Session update(String sessionId, SessionUpdateParam param) {
    return AsyncHelper.joinAndUnwrap(updateAsync(sessionId, param));
  }

  public CursorPage<Session> list(SessionListParam param) {
    return AsyncHelper.joinAndUnwrap(listAsync(param));
  }

  public Session archive(String sessionId) {
    return AsyncHelper.joinAndUnwrap(archiveAsync(sessionId));
  }

  public AgentStudioDeletionStatus delete(String sessionId) {
    return delete(sessionId, null, null);
  }

  public AgentStudioDeletionStatus delete(
      String sessionId, String apiKey, Map<String, String> headers) {
    return AsyncHelper.joinAndUnwrap(deleteAsync(sessionId, apiKey, headers));
  }

  public CompletableFuture<Session> createAsync(SessionCreateParam param) {
    if (param == null) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("param is required!"));
    }
    return AgentStudioHttp.post(transport, "sessions", param)
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, Session.class));
  }

  public CompletableFuture<Session> retrieveAsync(String sessionId) {
    return retrieveAsync(sessionId, null, null);
  }

  public CompletableFuture<Session> retrieveAsync(
      String sessionId, String apiKey, Map<String, String> headers) {
    if (sessionId == null || sessionId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("sessionId is required!"));
    }
    return AgentStudioHttp.get(transport, String.format("sessions/%s", sessionId), apiKey, headers)
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, Session.class));
  }

  public CompletableFuture<Session> updateAsync(String sessionId, SessionUpdateParam param) {
    if (sessionId == null || sessionId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("sessionId is required!"));
    }
    if (param == null) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("param is required!"));
    }
    return AgentStudioHttp.post(transport, String.format("sessions/%s", sessionId), param)
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, Session.class));
  }

  public CompletableFuture<CursorPage<Session>> listAsync(SessionListParam param) {
    if (param == null) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("param is required!"));
    }
    String query = param.toQueryString();
    String path = query.isEmpty() ? "sessions" : "sessions?" + query;
    return AgentStudioHttp.get(transport, path, null, null)
        .thenApply(
            env -> {
              Type type = new TypeToken<CursorPage<Session>>() {}.getType();
              CursorPage<Session> page = AgentStudioJson.fromEnvelope(env, type);
              page.setFetchNext(
                  cursor ->
                      listAsync(
                          SessionListParam.builder()
                              .limit(param.getLimit())
                              .agentId(param.getAgentId())
                              .statuses(param.getStatuses())
                              .createdAtGt(param.getCreatedAtGt())
                              .createdAtGte(param.getCreatedAtGte())
                              .createdAtLt(param.getCreatedAtLt())
                              .createdAtLte(param.getCreatedAtLte())
                              .page(cursor)
                              .build()));
              return page;
            });
  }

  public CompletableFuture<Session> archiveAsync(String sessionId) {
    if (sessionId == null || sessionId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("sessionId is required!"));
    }
    return AgentStudioHttp.post(
            transport,
            String.format("sessions/%s/archive", sessionId),
            SessionUpdateParam.builder().build())
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, Session.class));
  }

  public CompletableFuture<AgentStudioDeletionStatus> deleteAsync(String sessionId) {
    return deleteAsync(sessionId, null, null);
  }

  public CompletableFuture<AgentStudioDeletionStatus> deleteAsync(
      String sessionId, String apiKey, Map<String, String> headers) {
    if (sessionId == null || sessionId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("sessionId is required!"));
    }
    return AgentStudioHttp.delete(
            transport, String.format("sessions/%s", sessionId), apiKey, headers)
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, AgentStudioDeletionStatus.class));
  }
}
