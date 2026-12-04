// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.resource;

import com.alibaba.dashscope.applications.agentstudio.model.AgentStudioDeletionStatus;
import com.alibaba.dashscope.applications.agentstudio.model.Environment;
import com.alibaba.dashscope.applications.agentstudio.pagination.CursorPage;
import com.alibaba.dashscope.applications.agentstudio.param.EnvironmentCreateParam;
import com.alibaba.dashscope.applications.agentstudio.param.EnvironmentListParam;
import com.alibaba.dashscope.applications.agentstudio.param.EnvironmentUpdateParam;
import com.alibaba.dashscope.applications.agentstudio.protocol.ConnectionOptions;
import com.alibaba.dashscope.transport.HttpTransport;
import com.google.gson.reflect.TypeToken;
import java.lang.reflect.Type;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

public final class Environments {
  private final HttpTransport transport;

  public Environments(String baseUrl, ConnectionOptions connectionOptions, String apiKey) {
    this(AgentStudioTransports.forResource(baseUrl, apiKey, connectionOptions));
  }

  // Internal: mounted mode (AgentStudioClient wiring); not part of the stable surface.
  public Environments(HttpTransport transport) {
    this.transport = transport;
  }

  public Environment create(EnvironmentCreateParam param) {
    return AsyncHelper.joinAndUnwrap(createAsync(param));
  }

  public Environment retrieve(String environmentId) {
    return retrieve(environmentId, null, null);
  }

  public Environment retrieve(String environmentId, String apiKey, Map<String, String> headers) {
    return AsyncHelper.joinAndUnwrap(retrieveAsync(environmentId, apiKey, headers));
  }

  public Environment update(String environmentId, EnvironmentUpdateParam param) {
    return AsyncHelper.joinAndUnwrap(updateAsync(environmentId, param));
  }

  public CursorPage<Environment> list(EnvironmentListParam param) {
    return AsyncHelper.joinAndUnwrap(listAsync(param));
  }

  public Environment archive(String environmentId) {
    return AsyncHelper.joinAndUnwrap(archiveAsync(environmentId));
  }

  public AgentStudioDeletionStatus delete(String environmentId) {
    return delete(environmentId, null, null);
  }

  public AgentStudioDeletionStatus delete(
      String environmentId, String apiKey, Map<String, String> headers) {
    return AsyncHelper.joinAndUnwrap(deleteAsync(environmentId, apiKey, headers));
  }

  public CompletableFuture<Environment> createAsync(EnvironmentCreateParam param) {
    if (param == null) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("param is required!"));
    }
    return AsyncHelper.supplyAsync(() -> AgentStudioHttp.post(transport, "environments", param))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, Environment.class));
  }

  public CompletableFuture<Environment> retrieveAsync(String environmentId) {
    return retrieveAsync(environmentId, null, null);
  }

  public CompletableFuture<Environment> retrieveAsync(
      String environmentId, String apiKey, Map<String, String> headers) {
    if (environmentId == null || environmentId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("environmentId is required!"));
    }
    return AsyncHelper.supplyAsync(
            () ->
                AgentStudioHttp.get(
                    transport, String.format("environments/%s", environmentId), apiKey, headers))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, Environment.class));
  }

  public CompletableFuture<Environment> updateAsync(
      String environmentId, EnvironmentUpdateParam param) {
    if (environmentId == null || environmentId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("environmentId is required!"));
    }
    if (param == null) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("param is required!"));
    }
    return AsyncHelper.supplyAsync(
            () ->
                AgentStudioHttp.post(
                    transport, String.format("environments/%s", environmentId), param))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, Environment.class));
  }

  public CompletableFuture<CursorPage<Environment>> listAsync(EnvironmentListParam param) {
    if (param == null) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("param is required!"));
    }
    String query = param.toQueryString();
    String path = query.isEmpty() ? "environments" : "environments?" + query;
    return AsyncHelper.supplyAsync(() -> AgentStudioHttp.get(transport, path, null, null))
        .thenApply(
            env -> {
              Type type = new TypeToken<CursorPage<Environment>>() {}.getType();
              CursorPage<Environment> page = AgentStudioJson.fromEnvelope(env, type);
              page.setFetchNext(
                  cursor ->
                      listAsync(
                          EnvironmentListParam.builder()
                              .limit(param.getLimit())
                              .includeArchived(param.getIncludeArchived())
                              .page(cursor)
                              .build()));
              return page;
            });
  }

  public CompletableFuture<Environment> archiveAsync(String environmentId) {
    if (environmentId == null || environmentId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("environmentId is required!"));
    }
    return AsyncHelper.supplyAsync(
            () ->
                AgentStudioHttp.post(
                    transport,
                    String.format("environments/%s/archive", environmentId),
                    EnvironmentUpdateParam.builder().build()))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, Environment.class));
  }

  public CompletableFuture<AgentStudioDeletionStatus> deleteAsync(String environmentId) {
    return deleteAsync(environmentId, null, null);
  }

  public CompletableFuture<AgentStudioDeletionStatus> deleteAsync(
      String environmentId, String apiKey, Map<String, String> headers) {
    if (environmentId == null || environmentId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("environmentId is required!"));
    }
    return AsyncHelper.supplyAsync(
            () ->
                AgentStudioHttp.delete(
                    transport, String.format("environments/%s", environmentId), apiKey, headers))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, AgentStudioDeletionStatus.class));
  }
}
