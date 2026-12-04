// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.resource;

import com.alibaba.dashscope.applications.agentstudio.message.Message;
import com.alibaba.dashscope.applications.agentstudio.model.Session;
import com.alibaba.dashscope.applications.agentstudio.pagination.CursorPage;
import com.alibaba.dashscope.applications.agentstudio.param.SessionEventListParam;
import com.alibaba.dashscope.applications.agentstudio.param.SessionThreadListParam;
import com.alibaba.dashscope.applications.agentstudio.protocol.ConnectionOptions;
import com.alibaba.dashscope.transport.HttpTransport;
import com.google.gson.reflect.TypeToken;
import java.lang.reflect.Type;
import java.util.concurrent.CompletableFuture;

public final class SessionThreads {
  private final HttpTransport transport;
  private final SessionThreadEvents events;

  public SessionThreads(String baseUrl, ConnectionOptions connectionOptions, String apiKey) {
    this(AgentStudioTransports.forResource(baseUrl, apiKey, connectionOptions));
  }

  // Internal: mounted mode (AgentStudioClient wiring); not part of the stable surface.
  public SessionThreads(HttpTransport transport) {
    this.transport = transport;
    this.events = new SessionThreadEvents(transport);
  }

  public SessionThreadEvents events() {
    return events;
  }

  // ── sync ──

  public CursorPage<Session.SessionThread> list(String sessionId, SessionThreadListParam param) {
    return AsyncHelper.joinAndUnwrap(listAsync(sessionId, param));
  }

  public Session.SessionThread retrieve(String sessionId, String threadId) {
    return AsyncHelper.joinAndUnwrap(retrieveAsync(sessionId, threadId));
  }

  public Session.SessionThread archive(String sessionId, String threadId) {
    return AsyncHelper.joinAndUnwrap(archiveAsync(sessionId, threadId));
  }

  // ── async ──

  public CompletableFuture<CursorPage<Session.SessionThread>> listAsync(
      String sessionId, SessionThreadListParam param) {
    if (sessionId == null || sessionId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("sessionId is required!"));
    }
    if (param == null) {
      param = SessionThreadListParam.builder().build();
    }
    final SessionThreadListParam finalParam = param;
    String query = param.toQueryString();
    String path =
        query.isEmpty()
            ? String.format("sessions/%s/threads", sessionId)
            : String.format("sessions/%s/threads?%s", sessionId, query);
    return AsyncHelper.supplyAsync(() -> AgentStudioHttp.get(transport, path, null, null))
        .thenApply(
            env -> {
              Type type = new TypeToken<CursorPage<Session.SessionThread>>() {}.getType();
              CursorPage<Session.SessionThread> page = AgentStudioJson.fromEnvelope(env, type);
              page.setFetchNext(
                  cursor ->
                      listAsync(
                          sessionId,
                          SessionThreadListParam.builder()
                              .limit(finalParam.getLimit())
                              .page(cursor)
                              .build()));
              return page;
            });
  }

  public CompletableFuture<Session.SessionThread> retrieveAsync(String sessionId, String threadId) {
    if (sessionId == null || sessionId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("sessionId is required!"));
    }
    if (threadId == null || threadId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("threadId is required!"));
    }
    return AsyncHelper.supplyAsync(
            () ->
                AgentStudioHttp.get(
                    transport,
                    String.format("sessions/%s/threads/%s", sessionId, threadId),
                    null,
                    null))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, Session.SessionThread.class));
  }

  public CompletableFuture<Session.SessionThread> archiveAsync(String sessionId, String threadId) {
    if (sessionId == null || sessionId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("sessionId is required!"));
    }
    if (threadId == null || threadId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("threadId is required!"));
    }
    return AsyncHelper.supplyAsync(
            () ->
                AgentStudioHttp.post(
                    transport,
                    String.format("sessions/%s/threads/%s/archive", sessionId, threadId),
                    null))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, Session.SessionThread.class));
  }

  // ── nested: thread-scoped events ──

  public final class SessionThreadEvents {
    private final HttpTransport threadTransport;

    SessionThreadEvents(HttpTransport transport) {
      this.threadTransport = transport;
    }

    public CursorPage<Message> list(
        String sessionId, String threadId, SessionEventListParam param) {
      return AsyncHelper.joinAndUnwrap(listAsync(sessionId, threadId, param));
    }

    public CompletableFuture<CursorPage<Message>> listAsync(
        String sessionId, String threadId, SessionEventListParam param) {
      if (sessionId == null || sessionId.isEmpty()) {
        return AsyncHelper.failedFuture(new IllegalArgumentException("sessionId is required!"));
      }
      if (threadId == null || threadId.isEmpty()) {
        return AsyncHelper.failedFuture(new IllegalArgumentException("threadId is required!"));
      }
      if (param == null) {
        param = SessionEventListParam.builder().build();
      }
      final SessionEventListParam finalParam = param;
      String query = param.toQueryString();
      String basePath = String.format("sessions/%s/threads/%s/events", sessionId, threadId);
      String path = query.isEmpty() ? basePath : basePath + "?" + query;
      return AsyncHelper.supplyAsync(() -> AgentStudioHttp.get(threadTransport, path, null, null))
          .thenApply(
              env -> {
                Type type = new TypeToken<CursorPage<Message>>() {}.getType();
                CursorPage<Message> page = AgentStudioJson.fromEnvelope(env, type);
                page.setFetchNext(
                    cursor ->
                        listAsync(
                            sessionId,
                            threadId,
                            SessionEventListParam.builder()
                                .types(finalParam.getTypes())
                                .createdAtGt(finalParam.getCreatedAtGt())
                                .createdAtGte(finalParam.getCreatedAtGte())
                                .createdAtLt(finalParam.getCreatedAtLt())
                                .createdAtLte(finalParam.getCreatedAtLte())
                                .limit(finalParam.getLimit())
                                .order(finalParam.getOrder())
                                .page(cursor)
                                .build()));
                return page;
              });
    }
  }
}
