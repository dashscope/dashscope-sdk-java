// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.resource;

import com.alibaba.dashscope.applications.agentstudio.exception.InputRequiredException;
import com.alibaba.dashscope.applications.agentstudio.model.DynamicWorkflow;
import com.alibaba.dashscope.applications.agentstudio.pagination.CursorPage;
import com.alibaba.dashscope.applications.agentstudio.param.DynamicWorkflowCreateParam;
import com.alibaba.dashscope.applications.agentstudio.param.DynamicWorkflowListParam;
import com.alibaba.dashscope.applications.agentstudio.param.DynamicWorkflowUpdateParam;
import com.alibaba.dashscope.applications.agentstudio.param.DynamicWorkflowVersionListParam;
import com.alibaba.dashscope.applications.agentstudio.protocol.ConnectionOptions;
import com.alibaba.dashscope.transport.HttpTransport;
import com.google.gson.reflect.TypeToken;
import java.lang.reflect.Type;
import java.util.concurrent.CompletableFuture;

/** Published Workflow definitions. Execution is initiated by an Agent's Workflow tools. */
public final class DynamicWorkflows {
  private final HttpTransport transport;

  public DynamicWorkflows(String baseUrl, ConnectionOptions connectionOptions, String apiKey) {
    this(AgentStudioTransports.forResource(baseUrl, apiKey, connectionOptions));
  }

  // Internal: mounted mode (AgentStudioClient wiring); not part of the stable surface.
  public DynamicWorkflows(HttpTransport transport) {
    this.transport = transport;
  }

  public DynamicWorkflow create(DynamicWorkflowCreateParam param) {
    return AsyncHelper.joinAndUnwrap(createAsync(param));
  }

  public DynamicWorkflow retrieve(String workflowId) {
    return AsyncHelper.joinAndUnwrap(retrieveAsync(workflowId));
  }

  public DynamicWorkflow update(String workflowId, DynamicWorkflowUpdateParam param) {
    return AsyncHelper.joinAndUnwrap(updateAsync(workflowId, param));
  }

  public DynamicWorkflow archive(String workflowId) {
    return AsyncHelper.joinAndUnwrap(archiveAsync(workflowId));
  }

  public CursorPage<DynamicWorkflow> list(DynamicWorkflowListParam param) {
    return AsyncHelper.joinAndUnwrap(listAsync(param));
  }

  public CursorPage<DynamicWorkflow> listVersions(
      String workflowId, DynamicWorkflowVersionListParam param) {
    return AsyncHelper.joinAndUnwrap(listVersionsAsync(workflowId, param));
  }

  public DynamicWorkflow retrieveVersion(String workflowId, Integer version) {
    return AsyncHelper.joinAndUnwrap(retrieveVersionAsync(workflowId, version));
  }

  public CompletableFuture<DynamicWorkflow> createAsync(DynamicWorkflowCreateParam param) {
    if (param == null) {
      return AsyncHelper.failedFuture(new InputRequiredException("param is required!"));
    }
    return AsyncHelper.supplyAsync(
            () -> AgentStudioHttp.post(transport, "dynamic_workflows", param))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, DynamicWorkflow.class));
  }

  public CompletableFuture<DynamicWorkflow> retrieveAsync(String workflowId) {
    if (workflowId == null || workflowId.isEmpty()) {
      return AsyncHelper.failedFuture(new InputRequiredException("workflowId is required!"));
    }
    return AsyncHelper.supplyAsync(
            () -> AgentStudioHttp.get(transport, "dynamic_workflows/" + workflowId, null, null))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, DynamicWorkflow.class));
  }

  public CompletableFuture<DynamicWorkflow> updateAsync(
      String workflowId, DynamicWorkflowUpdateParam param) {
    if (workflowId == null || workflowId.isEmpty() || param == null) {
      return AsyncHelper.failedFuture(
          new InputRequiredException("workflowId and param are required!"));
    }
    return AsyncHelper.supplyAsync(
            () -> AgentStudioHttp.post(transport, "dynamic_workflows/" + workflowId, param))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, DynamicWorkflow.class));
  }

  public CompletableFuture<DynamicWorkflow> archiveAsync(String workflowId) {
    if (workflowId == null || workflowId.isEmpty()) {
      return AsyncHelper.failedFuture(new InputRequiredException("workflowId is required!"));
    }
    DynamicWorkflowUpdateParam.DynamicWorkflowUpdateParamBuilder<?, ?> builder =
        DynamicWorkflowUpdateParam.builder();
    return AsyncHelper.supplyAsync(
            () ->
                AgentStudioHttp.post(
                    transport, "dynamic_workflows/" + workflowId + "/archive", builder.build()))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, DynamicWorkflow.class));
  }

  public CompletableFuture<CursorPage<DynamicWorkflow>> listAsync(DynamicWorkflowListParam param) {
    if (param == null) {
      return AsyncHelper.failedFuture(new InputRequiredException("param is required!"));
    }
    String query = param.toQueryString();
    String path = query.isEmpty() ? "dynamic_workflows" : "dynamic_workflows?" + query;
    return AsyncHelper.supplyAsync(() -> AgentStudioHttp.get(transport, path, null, null))
        .thenApply(
            env -> {
              Type type = new TypeToken<CursorPage<DynamicWorkflow>>() {}.getType();
              CursorPage<DynamicWorkflow> page = AgentStudioJson.fromEnvelope(env, type);
              page.setFetchNext(
                  cursor ->
                      listAsync(
                          DynamicWorkflowListParam.builder()
                              .limit(param.getLimit())
                              .includeArchived(param.getIncludeArchived())
                              .page(cursor)
                              .build()));
              return page;
            });
  }

  public CompletableFuture<CursorPage<DynamicWorkflow>> listVersionsAsync(
      String workflowId, DynamicWorkflowVersionListParam param) {
    if (workflowId == null || workflowId.isEmpty()) {
      return AsyncHelper.failedFuture(new InputRequiredException("workflowId is required!"));
    }
    String query = param != null ? param.toQueryString() : "";
    String path = "dynamic_workflows/" + workflowId + "/versions";
    return AsyncHelper.supplyAsync(
            () ->
                AgentStudioHttp.get(
                    transport, query.isEmpty() ? path : path + "?" + query, null, null))
        .thenApply(
            env -> {
              Type type = new TypeToken<CursorPage<DynamicWorkflow>>() {}.getType();
              CursorPage<DynamicWorkflow> page = AgentStudioJson.fromEnvelope(env, type);
              page.setFetchNext(
                  cursor ->
                      listVersionsAsync(
                          workflowId,
                          DynamicWorkflowVersionListParam.builder()
                              .limit(param != null ? param.getLimit() : null)
                              .page(cursor)
                              .build()));
              return page;
            });
  }

  public CompletableFuture<DynamicWorkflow> retrieveVersionAsync(
      String workflowId, Integer version) {
    if (workflowId == null || workflowId.isEmpty() || version == null || version < 1) {
      return AsyncHelper.failedFuture(
          new InputRequiredException("workflowId and a positive version are required!"));
    }
    return AsyncHelper.supplyAsync(
            () ->
                AgentStudioHttp.get(
                    transport,
                    "dynamic_workflows/" + workflowId + "/versions/" + version,
                    null,
                    null))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, DynamicWorkflow.class));
  }
}
