// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.resource;

import com.alibaba.dashscope.applications.agentstudio.model.DeploymentRun;
import com.alibaba.dashscope.applications.agentstudio.pagination.CursorPage;
import com.alibaba.dashscope.applications.agentstudio.param.DeploymentRunListParam;
import com.alibaba.dashscope.applications.agentstudio.protocol.ConnectionOptions;
import com.alibaba.dashscope.transport.HttpTransport;
import com.google.gson.reflect.TypeToken;
import java.lang.reflect.Type;
import java.util.concurrent.CompletableFuture;

public final class DeploymentRuns {
  private final HttpTransport transport;

  public DeploymentRuns(String baseUrl, ConnectionOptions connectionOptions, String apiKey) {
    this(AgentStudioTransports.forResource(baseUrl, apiKey, connectionOptions));
  }

  // Internal: mounted mode (AgentStudioClient wiring); not part of the stable surface.
  public DeploymentRuns(HttpTransport transport) {
    this.transport = transport;
  }

  public DeploymentRun retrieve(String deploymentRunId) {
    return AsyncHelper.joinAndUnwrap(retrieveAsync(deploymentRunId));
  }

  public CursorPage<DeploymentRun> list(DeploymentRunListParam param) {
    return AsyncHelper.joinAndUnwrap(listAsync(param));
  }

  public CompletableFuture<DeploymentRun> retrieveAsync(String deploymentRunId) {
    if (deploymentRunId == null || deploymentRunId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("deploymentRunId is required!"));
    }
    return AsyncHelper.supplyAsync(
            () ->
                AgentStudioHttp.get(
                    transport, String.format("deployment_runs/%s", deploymentRunId), null, null))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, DeploymentRun.class));
  }

  public CompletableFuture<CursorPage<DeploymentRun>> listAsync(DeploymentRunListParam param) {
    if (param == null) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("param is required!"));
    }
    String query = param.toQueryString();
    String path = query.isEmpty() ? "deployment_runs" : "deployment_runs?" + query;
    return AsyncHelper.supplyAsync(() -> AgentStudioHttp.get(transport, path, null, null))
        .thenApply(
            env -> {
              Type type = new TypeToken<CursorPage<DeploymentRun>>() {}.getType();
              CursorPage<DeploymentRun> page = AgentStudioJson.fromEnvelope(env, type);
              page.setFetchNext(
                  cursor ->
                      listAsync(
                          DeploymentRunListParam.builder()
                              .limit(param.getLimit())
                              .page(cursor)
                              .build()));
              return page;
            });
  }
}
