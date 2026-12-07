// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.resource;

import com.alibaba.dashscope.applications.agentstudio.model.WebhookEndpoint;
import com.alibaba.dashscope.applications.agentstudio.model.WebhookEndpointList;
import com.alibaba.dashscope.applications.agentstudio.model.WebhookEvent;
import com.alibaba.dashscope.applications.agentstudio.model.WebhookSecretReset;
import com.alibaba.dashscope.applications.agentstudio.pagination.CursorPage;
import com.alibaba.dashscope.applications.agentstudio.param.WebhookEndpointCreateParam;
import com.alibaba.dashscope.applications.agentstudio.param.WebhookEndpointUpdateParam;
import com.alibaba.dashscope.applications.agentstudio.param.WebhookEventListParam;
import com.alibaba.dashscope.applications.agentstudio.protocol.ConnectionOptions;
import com.alibaba.dashscope.transport.HttpTransport;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;
import java.lang.reflect.Type;
import java.util.concurrent.CompletableFuture;

/** Managed Agent webhook endpoint APIs. */
public final class WebhookEndpoints {
  /** Relative path of the webhook endpoint collection. */
  private static final String RESOURCE_PATH = "webhook_endpoints";

  private final HttpTransport transport;

  public WebhookEndpoints(String baseUrl, ConnectionOptions connectionOptions, String apiKey) {
    this(AgentStudioTransports.forResource(baseUrl, apiKey, connectionOptions));
  }

  // Internal: mounted mode (AgentStudioClient wiring); not part of the stable surface.
  public WebhookEndpoints(HttpTransport transport) {
    this.transport = transport;
  }

  public WebhookEndpoint create(WebhookEndpointCreateParam param) {
    return AsyncHelper.joinAndUnwrap(createAsync(param));
  }

  public WebhookEndpoint retrieve(String webhookId) {
    return AsyncHelper.joinAndUnwrap(retrieveAsync(webhookId));
  }

  public WebhookEndpoint get(String webhookId) {
    return retrieve(webhookId);
  }

  public WebhookEndpointList list() {
    return AsyncHelper.joinAndUnwrap(listAsync());
  }

  public WebhookEndpoint update(String webhookId, WebhookEndpointUpdateParam param) {
    return AsyncHelper.joinAndUnwrap(updateAsync(webhookId, param));
  }

  public JsonObject delete(String webhookId) {
    return AsyncHelper.joinAndUnwrap(deleteAsync(webhookId));
  }

  public WebhookEndpoint enable(String webhookId) {
    return AsyncHelper.joinAndUnwrap(enableAsync(webhookId));
  }

  public WebhookEndpoint disable(String webhookId) {
    return AsyncHelper.joinAndUnwrap(disableAsync(webhookId));
  }

  public WebhookEvent test(String webhookId) {
    return AsyncHelper.joinAndUnwrap(testAsync(webhookId));
  }

  public WebhookSecretReset resetSecret(String webhookId) {
    return AsyncHelper.joinAndUnwrap(resetSecretAsync(webhookId));
  }

  public CursorPage<WebhookEvent> listEvents(String webhookId) {
    return listEvents(webhookId, WebhookEventListParam.builder().build());
  }

  public CursorPage<WebhookEvent> listEvents(String webhookId, WebhookEventListParam param) {
    return AsyncHelper.joinAndUnwrap(listEventsAsync(webhookId, param));
  }

  public CompletableFuture<WebhookEndpoint> createAsync(WebhookEndpointCreateParam param) {
    if (param == null) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("param is required!"));
    }
    return AsyncHelper.supplyAsync(() -> AgentStudioHttp.post(transport, RESOURCE_PATH, param))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, WebhookEndpoint.class));
  }

  public CompletableFuture<WebhookEndpoint> retrieveAsync(String webhookId) {
    if (isEmpty(webhookId)) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("webhookId is required!"));
    }
    return AsyncHelper.supplyAsync(
            () ->
                AgentStudioHttp.get(
                    transport, String.format("%s/%s", RESOURCE_PATH, webhookId), null, null))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, WebhookEndpoint.class));
  }

  public CompletableFuture<WebhookEndpoint> getAsync(String webhookId) {
    return retrieveAsync(webhookId);
  }

  public CompletableFuture<WebhookEndpointList> listAsync() {
    return AsyncHelper.supplyAsync(() -> AgentStudioHttp.get(transport, RESOURCE_PATH, null, null))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, WebhookEndpointList.class));
  }

  public CompletableFuture<WebhookEndpoint> updateAsync(
      String webhookId, WebhookEndpointUpdateParam param) {
    if (isEmpty(webhookId)) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("webhookId is required!"));
    }
    if (param == null) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("param is required!"));
    }
    return AsyncHelper.supplyAsync(
            () ->
                AgentStudioHttp.put(
                    transport, String.format("%s/%s", RESOURCE_PATH, webhookId), param))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, WebhookEndpoint.class));
  }

  public CompletableFuture<JsonObject> deleteAsync(String webhookId) {
    if (isEmpty(webhookId)) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("webhookId is required!"));
    }
    return AsyncHelper.supplyAsync(
            () ->
                AgentStudioHttp.delete(
                    transport, String.format("%s/%s", RESOURCE_PATH, webhookId), null, null))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, JsonObject.class));
  }

  public CompletableFuture<WebhookEndpoint> enableAsync(String webhookId) {
    return endpointActionAsync(webhookId, "enable");
  }

  public CompletableFuture<WebhookEndpoint> disableAsync(String webhookId) {
    return endpointActionAsync(webhookId, "disable");
  }

  public CompletableFuture<WebhookEvent> testAsync(String webhookId) {
    if (isEmpty(webhookId)) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("webhookId is required!"));
    }
    return AsyncHelper.supplyAsync(
            () -> AgentStudioHttp.post(transport, actionPath(webhookId, "test"), null))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, WebhookEvent.class));
  }

  public CompletableFuture<WebhookSecretReset> resetSecretAsync(String webhookId) {
    if (isEmpty(webhookId)) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("webhookId is required!"));
    }
    return AsyncHelper.supplyAsync(
            () -> AgentStudioHttp.post(transport, actionPath(webhookId, "reset_secret"), null))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, WebhookSecretReset.class));
  }

  public CompletableFuture<CursorPage<WebhookEvent>> listEventsAsync(String webhookId) {
    return listEventsAsync(webhookId, WebhookEventListParam.builder().build());
  }

  public CompletableFuture<CursorPage<WebhookEvent>> listEventsAsync(
      String webhookId, WebhookEventListParam param) {
    if (isEmpty(webhookId)) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("webhookId is required!"));
    }
    if (param == null) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("param is required!"));
    }
    String query = param.toQueryString();
    String path = String.format("%s/%s/events", RESOURCE_PATH, webhookId);
    return AsyncHelper.supplyAsync(
            () ->
                AgentStudioHttp.get(
                    transport, query.isEmpty() ? path : path + "?" + query, null, null))
        .thenApply(
            env -> {
              Type type = new TypeToken<CursorPage<WebhookEvent>>() {}.getType();
              CursorPage<WebhookEvent> page = AgentStudioJson.fromEnvelope(env, type);
              page.setFetchNext(
                  cursor ->
                      listEventsAsync(
                          webhookId,
                          WebhookEventListParam.builder()
                              .limit(param.getLimit())
                              .page(cursor)
                              .build()));
              return page;
            });
  }

  private CompletableFuture<WebhookEndpoint> endpointActionAsync(String webhookId, String action) {
    if (isEmpty(webhookId)) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("webhookId is required!"));
    }
    return AsyncHelper.supplyAsync(
            () -> AgentStudioHttp.post(transport, actionPath(webhookId, action), null))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, WebhookEndpoint.class));
  }

  private static String actionPath(String webhookId, String action) {
    return String.format("%s/%s/%s", RESOURCE_PATH, webhookId, action);
  }

  private boolean isEmpty(String value) {
    return value == null || value.isEmpty();
  }
}
