// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.resource;

import com.alibaba.dashscope.applications.agentstudio.model.AgentStudioDeletionStatus;
import com.alibaba.dashscope.applications.agentstudio.model.Session;
import com.alibaba.dashscope.applications.agentstudio.pagination.CursorPage;
import com.alibaba.dashscope.applications.agentstudio.param.SessionResourceAddParam;
import com.alibaba.dashscope.applications.agentstudio.param.SessionResourceListParam;
import com.alibaba.dashscope.applications.agentstudio.protocol.ConnectionOptions;
import com.alibaba.dashscope.transport.HttpTransport;
import com.google.gson.reflect.TypeToken;
import java.lang.reflect.Type;
import java.util.concurrent.CompletableFuture;

public final class SessionResources {
  private final HttpTransport transport;

  public SessionResources(String baseUrl, ConnectionOptions connectionOptions, String apiKey) {
    this(AgentStudioTransports.forResource(baseUrl, apiKey, connectionOptions));
  }

  // Internal: mounted mode (AgentStudioClient wiring); not part of the stable surface.
  public SessionResources(HttpTransport transport) {
    this.transport = transport;
  }

  public Session.SessionResource add(String sessionId, SessionResourceAddParam param) {
    return AsyncHelper.joinAndUnwrap(addAsync(sessionId, param));
  }

  public Session.SessionResource retrieve(String sessionId, String resourceId) {
    return AsyncHelper.joinAndUnwrap(retrieveAsync(sessionId, resourceId));
  }

  public CursorPage<Session.SessionResource> list(
      String sessionId, SessionResourceListParam param) {
    return AsyncHelper.joinAndUnwrap(listAsync(sessionId, param));
  }

  public AgentStudioDeletionStatus delete(String sessionId, String resourceId) {
    return AsyncHelper.joinAndUnwrap(deleteAsync(sessionId, resourceId));
  }

  // ── async ──

  public CompletableFuture<Session.SessionResource> addAsync(
      String sessionId, SessionResourceAddParam param) {
    if (sessionId == null || sessionId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("sessionId is required!"));
    }
    if (param == null) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("param is required!"));
    }
    return AsyncHelper.supplyAsync(
            () ->
                AgentStudioHttp.post(
                    transport, String.format("sessions/%s/resources", sessionId), param))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, Session.SessionResource.class));
  }

  public CompletableFuture<Session.SessionResource> retrieveAsync(
      String sessionId, String resourceId) {
    if (sessionId == null || sessionId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("sessionId is required!"));
    }
    if (resourceId == null || resourceId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("resourceId is required!"));
    }
    return AsyncHelper.supplyAsync(
            () ->
                AgentStudioHttp.get(
                    transport,
                    String.format("sessions/%s/resources/%s", sessionId, resourceId),
                    null,
                    null))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, Session.SessionResource.class));
  }

  public CompletableFuture<CursorPage<Session.SessionResource>> listAsync(
      String sessionId, SessionResourceListParam param) {
    if (sessionId == null || sessionId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("sessionId is required!"));
    }
    if (param == null) {
      param = SessionResourceListParam.builder().build();
    }
    final SessionResourceListParam finalParam = param;
    String query = param.toQueryString();
    String path =
        query.isEmpty()
            ? String.format("sessions/%s/resources", sessionId)
            : String.format("sessions/%s/resources?%s", sessionId, query);
    return AsyncHelper.supplyAsync(() -> AgentStudioHttp.get(transport, path, null, null))
        .thenApply(
            env -> {
              Type type = new TypeToken<CursorPage<Session.SessionResource>>() {}.getType();
              CursorPage<Session.SessionResource> page = AgentStudioJson.fromEnvelope(env, type);
              page.setFetchNext(
                  cursor ->
                      listAsync(
                          sessionId,
                          SessionResourceListParam.builder()
                              .limit(finalParam.getLimit())
                              .page(cursor)
                              .build()));
              return page;
            });
  }

  public CompletableFuture<AgentStudioDeletionStatus> deleteAsync(
      String sessionId, String resourceId) {
    if (sessionId == null || sessionId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("sessionId is required!"));
    }
    if (resourceId == null || resourceId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("resourceId is required!"));
    }
    return AsyncHelper.supplyAsync(
            () ->
                AgentStudioHttp.delete(
                    transport,
                    String.format("sessions/%s/resources/%s", sessionId, resourceId),
                    null,
                    null))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, AgentStudioDeletionStatus.class));
  }
}
