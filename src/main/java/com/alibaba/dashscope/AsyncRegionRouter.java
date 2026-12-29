// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import com.alibaba.dashscope.errors.DashScopeException;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * Async counterpart of {@link RegionRouter}: explicit cross-region model discovery (opt-in),
 * probing each per-region client's catalog sequentially and aggregating availability. A failed
 * probe is recorded as an error entry and never aborts the walk.
 *
 * <p>Discovery only: this router does not route inference requests and performs no automatic
 * cross-region fallback. Each map key must be a safe DNS label equal to that client's own
 * configured region — region/workspace/key are one config unit.
 */
public final class AsyncRegionRouter {
  private final Map<String, DashScopeAsyncClient> clients;
  private final AsyncRouterModels models;

  public AsyncRegionRouter(Map<String, DashScopeAsyncClient> clients, boolean allowCrossRegion) {
    RegionRouter.gate(allowCrossRegion);
    RegionRouter.requireClients(clients);
    LinkedHashMap<String, DashScopeAsyncClient> copy = new LinkedHashMap<>();
    for (Map.Entry<String, DashScopeAsyncClient> e : clients.entrySet()) {
      String region = e.getKey();
      DashScopeAsyncClient client = e.getValue();
      RegionRouter.requireRegionKey(region);
      if (client == null) {
        throw new IllegalArgumentException("clients['" + region + "'] is null");
      }
      RegionRouter.requireRegionMatch(region, client.config().getRegion());
      copy.put(region, client);
    }
    this.clients = Collections.unmodifiableMap(copy);
    this.models = new AsyncRouterModels(this.clients);
  }

  public AsyncRouterModels models() {
    return models;
  }

  /** Async catalog discovery surface bound to this router's per-region clients. */
  public static final class AsyncRouterModels {
    private final Map<String, DashScopeAsyncClient> clients;

    private AsyncRouterModels(Map<String, DashScopeAsyncClient> clients) {
      this.clients = clients;
    }

    public CompletableFuture<ModelAvailability> availableRegions(String model) {
      return availableRegions(model, null, false);
    }

    /**
     * Probe every region sequentially (chained futures, no executor thread blocked on a walk);
     * {@code timeout} bounds each catalog read (null = client default) and {@code refresh} bypasses
     * the catalog cache lookup.
     */
    public CompletableFuture<ModelAvailability> availableRegions(
        String model, Duration timeout, boolean refresh) {
      if (model == null || model.trim().isEmpty()) {
        CompletableFuture<ModelAvailability> f = new CompletableFuture<>();
        f.completeExceptionally(new IllegalArgumentException("model must be a non-empty model id"));
        return f;
      }
      LinkedHashMap<String, RegionModelInfo> acc = new LinkedHashMap<>();
      CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
      for (Map.Entry<String, DashScopeAsyncClient> e : clients.entrySet()) {
        String region = e.getKey();
        DashScopeAsyncClient client = e.getValue();
        chain =
            chain.thenCompose(
                ignored ->
                    client
                        .models()
                        .findCatalogModel(model, timeout, refresh)
                        .handle(
                            (entry, err) -> {
                              if (err != null) {
                                Throwable cause =
                                    err instanceof CompletionException && err.getCause() != null
                                        ? err.getCause()
                                        : err;
                                if (cause instanceof DashScopeException) {
                                  DashScopeException de = (DashScopeException) cause;
                                  return new RegionModelInfo(
                                      region, false, null, de.getCode() + ": " + de.getMessage());
                                }
                                throw new CompletionException(cause); // non-SDK errors propagate
                              }
                              return new RegionModelInfo(region, entry != null, entry, null);
                            })
                        .thenAccept(info -> acc.put(region, info)));
      }
      return chain.thenApply(ignored -> new ModelAvailability(model, acc));
    }
  }
}
