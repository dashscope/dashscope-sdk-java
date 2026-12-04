// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.resource;

import com.alibaba.dashscope.applications.agentstudio.model.Deployment;
import com.alibaba.dashscope.applications.agentstudio.model.DeploymentRun;
import com.alibaba.dashscope.applications.agentstudio.pagination.CursorPage;
import com.alibaba.dashscope.applications.agentstudio.param.DeploymentCreateParam;
import com.alibaba.dashscope.applications.agentstudio.param.DeploymentListParam;
import com.alibaba.dashscope.applications.agentstudio.param.DeploymentRunListParam;
import com.alibaba.dashscope.applications.agentstudio.param.DeploymentUpdateParam;
import com.alibaba.dashscope.applications.agentstudio.protocol.ConnectionOptions;
import com.alibaba.dashscope.transport.HttpTransport;
import com.google.gson.reflect.TypeToken;
import java.lang.reflect.Type;
import java.util.concurrent.CompletableFuture;

public final class Deployments {
  private final HttpTransport transport;

  public Deployments(String baseUrl, ConnectionOptions connectionOptions, String apiKey) {
    this(AgentStudioTransports.forResource(baseUrl, apiKey, connectionOptions));
  }

  // Internal: mounted mode (AgentStudioClient wiring); not part of the stable surface.
  public Deployments(HttpTransport transport) {
    this.transport = transport;
  }

  public Deployment create(DeploymentCreateParam param) {
    return AsyncHelper.joinAndUnwrap(createAsync(param));
  }

  public Deployment retrieve(String deploymentId) {
    return AsyncHelper.joinAndUnwrap(retrieveAsync(deploymentId));
  }

  public Deployment update(String deploymentId, DeploymentUpdateParam param) {
    return AsyncHelper.joinAndUnwrap(updateAsync(deploymentId, param));
  }

  public CursorPage<Deployment> list(DeploymentListParam param) {
    return AsyncHelper.joinAndUnwrap(listAsync(param));
  }

  public Deployment pause(String deploymentId) {
    return AsyncHelper.joinAndUnwrap(pauseAsync(deploymentId));
  }

  public Deployment unpause(String deploymentId) {
    return AsyncHelper.joinAndUnwrap(unpauseAsync(deploymentId));
  }

  public Deployment archive(String deploymentId) {
    return AsyncHelper.joinAndUnwrap(archiveAsync(deploymentId));
  }

  public DeploymentRun run(String deploymentId) {
    return AsyncHelper.joinAndUnwrap(runAsync(deploymentId));
  }

  public CursorPage<DeploymentRun> listRuns(String deploymentId, DeploymentRunListParam param) {
    return AsyncHelper.joinAndUnwrap(listRunsAsync(deploymentId, param));
  }

  public CompletableFuture<Deployment> createAsync(DeploymentCreateParam param) {
    if (param == null) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("param is required!"));
    }
    return AsyncHelper.supplyAsync(() -> AgentStudioHttp.post(transport, "deployments", param))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, Deployment.class));
  }

  public CompletableFuture<Deployment> retrieveAsync(String deploymentId) {
    if (isBlank(deploymentId)) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("deploymentId is required!"));
    }
    return AsyncHelper.supplyAsync(
            () ->
                AgentStudioHttp.get(
                    transport, String.format("deployments/%s", deploymentId), null, null))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, Deployment.class));
  }

  public CompletableFuture<Deployment> updateAsync(
      String deploymentId, DeploymentUpdateParam param) {
    if (isBlank(deploymentId)) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("deploymentId is required!"));
    }
    if (param == null) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("param is required!"));
    }
    return AsyncHelper.supplyAsync(
            () ->
                AgentStudioHttp.post(
                    transport, String.format("deployments/%s", deploymentId), param))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, Deployment.class));
  }

  public CompletableFuture<CursorPage<Deployment>> listAsync(DeploymentListParam param) {
    if (param == null) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("param is required!"));
    }
    String query = param.toQueryString();
    String path = query.isEmpty() ? "deployments" : "deployments?" + query;
    return AsyncHelper.supplyAsync(() -> AgentStudioHttp.get(transport, path, null, null))
        .thenApply(
            env -> {
              Type type = new TypeToken<CursorPage<Deployment>>() {}.getType();
              CursorPage<Deployment> page = AgentStudioJson.fromEnvelope(env, type);
              page.setFetchNext(
                  cursor ->
                      listAsync(
                          DeploymentListParam.builder()
                              .agentId(param.getAgentId())
                              .keyword(param.getKeyword())
                              .status(param.getStatus())
                              .includeArchived(param.getIncludeArchived())
                              .limit(param.getLimit())
                              .createdAtGte(param.getCreatedAtGte())
                              .createdAtLte(param.getCreatedAtLte())
                              .page(cursor)
                              .build()));
              return page;
            });
  }

  public CompletableFuture<Deployment> pauseAsync(String deploymentId) {
    return lifecycleAsync(deploymentId, "pause");
  }

  public CompletableFuture<Deployment> unpauseAsync(String deploymentId) {
    return lifecycleAsync(deploymentId, "unpause");
  }

  public CompletableFuture<Deployment> archiveAsync(String deploymentId) {
    return lifecycleAsync(deploymentId, "archive");
  }

  public CompletableFuture<DeploymentRun> runAsync(String deploymentId) {
    if (isBlank(deploymentId)) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("deploymentId is required!"));
    }
    return AsyncHelper.supplyAsync(
            () ->
                AgentStudioHttp.post(
                    transport,
                    String.format("deployments/%s/run", deploymentId),
                    DeploymentUpdateParam.builder().build()))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, DeploymentRun.class));
  }

  public CompletableFuture<CursorPage<DeploymentRun>> listRunsAsync(
      String deploymentId, DeploymentRunListParam param) {
    if (isBlank(deploymentId)) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("deploymentId is required!"));
    }
    if (param == null) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("param is required!"));
    }
    String query = param.toQueryString();
    String basePath = String.format("deployments/%s/runs", deploymentId);
    String path = query.isEmpty() ? basePath : basePath + "?" + query;
    return AsyncHelper.supplyAsync(() -> AgentStudioHttp.get(transport, path, null, null))
        .thenApply(
            env -> {
              Type type = new TypeToken<CursorPage<DeploymentRun>>() {}.getType();
              CursorPage<DeploymentRun> page = AgentStudioJson.fromEnvelope(env, type);
              page.setFetchNext(
                  cursor ->
                      listRunsAsync(
                          deploymentId,
                          DeploymentRunListParam.builder()
                              .limit(param.getLimit())
                              .page(cursor)
                              .build()));
              return page;
            });
  }

  private CompletableFuture<Deployment> lifecycleAsync(String deploymentId, String action) {
    if (isBlank(deploymentId)) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("deploymentId is required!"));
    }
    return AsyncHelper.supplyAsync(
            () ->
                AgentStudioHttp.post(
                    transport,
                    String.format("deployments/%s/%s", deploymentId, action),
                    DeploymentUpdateParam.builder().build()))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, Deployment.class));
  }

  private static boolean isBlank(String value) {
    return value == null || value.isEmpty();
  }
}
