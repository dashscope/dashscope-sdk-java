// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.resource;

import com.alibaba.dashscope.applications.agentstudio.model.Agent;
import com.alibaba.dashscope.applications.agentstudio.model.AgentVersion;
import com.alibaba.dashscope.applications.agentstudio.pagination.CursorPage;
import com.alibaba.dashscope.applications.agentstudio.param.AgentCreateParam;
import com.alibaba.dashscope.applications.agentstudio.param.AgentListParam;
import com.alibaba.dashscope.applications.agentstudio.param.AgentUpdateParam;
import com.alibaba.dashscope.applications.agentstudio.protocol.ConnectionOptions;
import com.alibaba.dashscope.transport.HttpTransport;
import com.google.gson.reflect.TypeToken;
import java.lang.reflect.Type;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

public final class Agents {
  private final HttpTransport transport;

  public Agents(String baseUrl, ConnectionOptions connectionOptions, String apiKey) {
    this(AgentStudioTransports.forResource(baseUrl, apiKey, connectionOptions));
  }

  // Internal: mounted mode (AgentStudioClient wiring); not part of the stable surface.
  public Agents(HttpTransport transport) {
    this.transport = transport;
  }

  public Agent create(AgentCreateParam param) {
    return AsyncHelper.joinAndUnwrap(createAsync(param));
  }

  public Agent retrieve(String agentId) {
    return retrieve(agentId, null, null, null);
  }

  public Agent retrieve(String agentId, Integer version) {
    return retrieve(agentId, version, null, null);
  }

  public Agent retrieve(String agentId, String apiKey, Map<String, String> headers) {
    return retrieve(agentId, null, apiKey, headers);
  }

  public Agent retrieve(
      String agentId, Integer version, String apiKey, Map<String, String> headers) {
    return AsyncHelper.joinAndUnwrap(retrieveAsync(agentId, version, apiKey, headers));
  }

  public Agent update(String agentId, AgentUpdateParam param) {
    return AsyncHelper.joinAndUnwrap(updateAsync(agentId, param));
  }

  public CursorPage<Agent> list(AgentListParam param) {
    return AsyncHelper.joinAndUnwrap(listAsync(param));
  }

  public Agent archive(String agentId) {
    return AsyncHelper.joinAndUnwrap(archiveAsync(agentId));
  }

  public CursorPage<AgentVersion> listVersions(String agentId, AgentListParam param) {
    return AsyncHelper.joinAndUnwrap(listVersionsAsync(agentId, param));
  }

  public CompletableFuture<Agent> createAsync(AgentCreateParam param) {
    if (param == null) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("param is required!"));
    }
    try {
      param.validate();
    } catch (IllegalArgumentException e) {
      return AsyncHelper.failedFuture(e);
    }
    return AsyncHelper.supplyAsync(() -> AgentStudioHttp.post(transport, "agents", param))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, Agent.class));
  }

  public CompletableFuture<Agent> retrieveAsync(String agentId) {
    return retrieveAsync(agentId, null, null, null);
  }

  public CompletableFuture<Agent> retrieveAsync(String agentId, Integer version) {
    return retrieveAsync(agentId, version, null, null);
  }

  public CompletableFuture<Agent> retrieveAsync(
      String agentId, String apiKey, Map<String, String> headers) {
    return retrieveAsync(agentId, null, apiKey, headers);
  }

  public CompletableFuture<Agent> retrieveAsync(
      String agentId, Integer version, String apiKey, Map<String, String> headers) {
    if (agentId == null || agentId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("agentId is required!"));
    }
    String path =
        version != null
            ? String.format("agents/%s?version=%d", agentId, version)
            : String.format("agents/%s", agentId);
    return AsyncHelper.supplyAsync(() -> AgentStudioHttp.get(transport, path, apiKey, headers))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, Agent.class));
  }

  public CompletableFuture<Agent> updateAsync(String agentId, AgentUpdateParam param) {
    if (agentId == null || agentId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("agentId is required!"));
    }
    if (param == null) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("param is required!"));
    }
    try {
      param.validate();
    } catch (IllegalArgumentException e) {
      return AsyncHelper.failedFuture(e);
    }
    return AsyncHelper.supplyAsync(
            () -> AgentStudioHttp.post(transport, String.format("agents/%s", agentId), param))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, Agent.class));
  }

  public CompletableFuture<CursorPage<Agent>> listAsync(AgentListParam param) {
    if (param == null) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("param is required!"));
    }
    String query = param.toQueryString();
    String path = query.isEmpty() ? "agents" : "agents?" + query;
    return AsyncHelper.supplyAsync(() -> AgentStudioHttp.get(transport, path, null, null))
        .thenApply(
            env -> {
              Type type = new TypeToken<CursorPage<Agent>>() {}.getType();
              CursorPage<Agent> page = AgentStudioJson.fromEnvelope(env, type);
              page.setFetchNext(
                  cursor ->
                      listAsync(
                          AgentListParam.builder()
                              .limit(param.getLimit())
                              .includeArchived(param.getIncludeArchived())
                              .page(cursor)
                              .build()));
              return page;
            });
  }

  public CompletableFuture<Agent> archiveAsync(String agentId) {
    if (agentId == null || agentId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("agentId is required!"));
    }
    return AsyncHelper.supplyAsync(
            () ->
                AgentStudioHttp.post(
                    transport,
                    String.format("agents/%s/archive", agentId),
                    AgentUpdateParam.builder().build()))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, Agent.class));
  }

  public CompletableFuture<CursorPage<AgentVersion>> listVersionsAsync(
      String agentId, AgentListParam param) {
    if (agentId == null || agentId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("agentId is required!"));
    }
    String query = param != null ? param.toQueryString() : "";
    String path = String.format("agents/%s/versions", agentId);
    return AsyncHelper.supplyAsync(
            () ->
                AgentStudioHttp.get(
                    transport, query.isEmpty() ? path : path + "?" + query, null, null))
        .thenApply(
            env -> {
              Type type = new TypeToken<CursorPage<AgentVersion>>() {}.getType();
              CursorPage<AgentVersion> page = AgentStudioJson.fromEnvelope(env, type);
              page.setFetchNext(
                  cursor ->
                      listVersionsAsync(
                          agentId,
                          AgentListParam.builder()
                              .limit(param != null ? param.getLimit() : null)
                              .includeArchived(param != null ? param.getIncludeArchived() : null)
                              .page(cursor)
                              .build()));
              return page;
            });
  }
}
