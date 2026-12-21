// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.resource;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.applications.agentstudio.AgentStudioConstants;
import com.alibaba.dashscope.applications.agentstudio.message.Message;
import com.alibaba.dashscope.applications.agentstudio.model.DeliveryMode;
import com.alibaba.dashscope.applications.agentstudio.pagination.CursorPage;
import com.alibaba.dashscope.applications.agentstudio.param.SessionEventListParam;
import com.alibaba.dashscope.applications.agentstudio.param.SessionEventSendParam;
import com.alibaba.dashscope.applications.agentstudio.protocol.ConnectionOptions;
import com.alibaba.dashscope.transport.AgentStudioTransport;
import com.alibaba.dashscope.transport.sse.SseStream;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;
import java.io.Closeable;
import java.lang.reflect.Type;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;

public final class SessionEvents implements Closeable {
  private final AgentStudioTransport transport;
  private final boolean defaultStreamRoot;

  public SessionEvents(String baseUrl, ConnectionOptions connectionOptions, String apiKey) {
    this(
        AgentStudioTransports.forResource(baseUrl, apiKey, connectionOptions),
        baseUrl == null || baseUrl.isEmpty());
  }

  // Internal: mounted mode (AgentStudioClient wiring); not part of the stable surface.
  public SessionEvents(AgentStudioTransport transport) {
    this(transport, false);
  }

  SessionEvents(AgentStudioTransport transport, boolean defaultStreamRoot) {
    this.transport = transport;
    this.defaultStreamRoot = defaultStreamRoot;
  }

  public JsonObject send(String sessionId, List<JsonObject> events) {
    return send(sessionId, events, null);
  }

  public JsonObject send(String sessionId, List<JsonObject> events, DeliveryMode delivery) {
    return AsyncHelper.joinAndUnwrap(sendAsync(sessionId, events, delivery));
  }

  public CursorPage<Message> list(String sessionId, SessionEventListParam param) {
    return AsyncHelper.joinAndUnwrap(listAsync(sessionId, param));
  }

  public CompletableFuture<JsonObject> sendAsync(String sessionId, List<JsonObject> events) {
    return sendAsync(sessionId, events, null);
  }

  public CompletableFuture<JsonObject> sendAsync(
      String sessionId, List<JsonObject> events, DeliveryMode delivery) {
    if (sessionId == null || sessionId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("sessionId is required!"));
    }
    if (events == null || events.isEmpty()) {
      return AsyncHelper.failedFuture(
          new IllegalArgumentException("events must contain at least 1 entry"));
    }
    SessionEventSendParam param =
        SessionEventSendParam.builder().input(events).delivery(delivery).build();
    return AgentStudioHttp.post(transport, String.format("sessions/%s/events", sessionId), param)
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, JsonObject.class));
  }

  public CompletableFuture<CursorPage<Message>> listAsync(
      String sessionId, SessionEventListParam param) {
    if (sessionId == null || sessionId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("sessionId is required!"));
    }
    if (param == null) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("param is required!"));
    }
    String query = param.toQueryString();
    String path = String.format("sessions/%s/events", sessionId);
    return AgentStudioHttp.get(transport, query.isEmpty() ? path : path + "?" + query, null, null)
        .thenApply(
            env -> {
              Type type = new TypeToken<CursorPage<Message>>() {}.getType();
              CursorPage<Message> page = AgentStudioJson.fromEnvelope(env, type);
              page.setFetchNext(
                  cursor ->
                      listAsync(
                          sessionId,
                          SessionEventListParam.builder()
                              .types(param.getTypes())
                              .createdAtGt(param.getCreatedAtGt())
                              .createdAtGte(param.getCreatedAtGte())
                              .createdAtLt(param.getCreatedAtLt())
                              .createdAtLte(param.getCreatedAtLte())
                              .limit(param.getLimit())
                              .order(param.getOrder())
                              .page(cursor)
                              .build()));
              return page;
            });
  }

  public AgentStudioEventStream stream(String sessionId) {
    return stream(sessionId, null, AgentStudioConstants.DEFAULT_TIMEOUT_MS);
  }

  public AgentStudioEventStream stream(String sessionId, long timeoutMs) {
    return stream(sessionId, null, timeoutMs);
  }

  /**
   * Open the SSE stream, optionally opting into incremental text deltas.
   *
   * <p>{@code eventDeltas} accepts {@code "message"} and/or {@code "reasoning"} (aliases {@code
   * "agent.message"}/{@code "agent.thinking"}). When set, the stream emits {@code
   * event_start}/{@code event_delta} frames carrying partial text — consume via {@link
   * AgentStudioEventStream#textDeltas()}.
   */
  public AgentStudioEventStream stream(String sessionId, List<String> eventDeltas) {
    return stream(sessionId, eventDeltas, AgentStudioConstants.DEFAULT_TIMEOUT_MS);
  }

  /** Opens the SSE stream on the shared transport: read timeout equals {@code timeoutMs}. */
  public AgentStudioEventStream stream(String sessionId, List<String> eventDeltas, long timeoutMs) {
    String path = String.format("/sessions/%s/events/stream", sessionId);
    if (eventDeltas != null && !eventDeltas.isEmpty()) {
      StringBuilder qs = new StringBuilder("?");
      for (int i = 0; i < eventDeltas.size(); i++) {
        if (i > 0) qs.append("&");
        qs.append("event_deltas[]=").append(eventDeltas.get(i));
      }
      path += qs;
    }
    RequestOptions.Builder options = RequestOptions.builder().timeout(Duration.ofMillis(timeoutMs));
    String root =
        defaultStreamRoot
            ? AgentStudioTransports.specialRoot(false)
            : transport.config().getBaseUrl();
    SseStream sse = transport.stream(root, path, options.build());
    return new AgentStudioEventStream(sse, timeoutMs);
  }

  /**
   * No-op: the stream rides the shared transport whose lifecycle is governed by the owning client.
   */
  @Override
  public void close() {}
}
