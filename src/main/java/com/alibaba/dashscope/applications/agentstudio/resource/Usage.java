// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.resource;

import com.alibaba.dashscope.applications.agentstudio.common.FlattenResultBase;
import com.alibaba.dashscope.applications.agentstudio.exception.InputRequiredException;
import com.alibaba.dashscope.applications.agentstudio.param.UsageQueryParam;
import com.alibaba.dashscope.applications.agentstudio.protocol.ConnectionOptions;
import com.alibaba.dashscope.transport.HttpTransport;
import com.google.gson.JsonObject;
import java.util.concurrent.CompletableFuture;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** Usage totals and cursor-paginated trends, using the shared HTTP transport. */
public final class Usage {
  private final HttpTransport transport;

  public Usage(String baseUrl, ConnectionOptions connectionOptions, String apiKey) {
    this(AgentStudioTransports.forResource(baseUrl, apiKey, connectionOptions));
  }

  // Internal: mounted mode (AgentStudioClient wiring); not part of the stable surface.
  public Usage(HttpTransport transport) {
    this.transport = transport;
  }

  public Result summary(UsageQueryParam param) {
    return AsyncHelper.joinAndUnwrap(summaryAsync(param));
  }

  public Result trend(UsageQueryParam param) {
    return AsyncHelper.joinAndUnwrap(trendAsync(param));
  }

  public CompletableFuture<Result> summaryAsync(UsageQueryParam param) {
    return query("usage/summary", param);
  }

  public CompletableFuture<Result> trendAsync(UsageQueryParam param) {
    return query("usage/trend", param);
  }

  private CompletableFuture<Result> query(String path, UsageQueryParam param) {
    if (param == null) {
      return AsyncHelper.failedFuture(new InputRequiredException("param is required!"));
    }
    return AsyncHelper.supplyAsync(() -> AgentStudioHttp.post(transport, path, param))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, Result.class));
  }

  /** Complete data envelope, retaining null metrics, units, breakdowns and opaque page tokens. */
  @Data
  @EqualsAndHashCode(callSuper = true)
  public static class Result extends FlattenResultBase {
    private JsonObject data;
  }
}
