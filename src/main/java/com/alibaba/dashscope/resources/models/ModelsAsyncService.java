// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.models;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.resources.AsyncFutures;
import com.alibaba.dashscope.types.models.Model;
import com.alibaba.dashscope.types.models.ModelList;
import com.alibaba.dashscope.types.models.ModelsListParams;
import io.reactivex.BackpressureStrategy;
import io.reactivex.Flowable;
import java.time.Duration;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** Async variant of {@link ModelsService}. */
public final class ModelsAsyncService {
  private final ModelsService sync;
  private final Executor executor;
  private final ModelLimitsAsyncService limits;
  private final ModelPermissionsAsyncService permissions;

  public ModelsAsyncService(ModelsService sync, Executor executor) {
    this.sync = sync;
    this.executor = executor;
    this.limits = new ModelLimitsAsyncService(sync.limits(), executor);
    this.permissions = new ModelPermissionsAsyncService(sync.permissions(), executor);
  }

  /** Read-only rate-limit quotas ({@code /models/limits}). */
  public ModelLimitsAsyncService limits() {
    return limits;
  }

  /** Read-only authorization flags ({@code /models/permissions}). */
  public ModelPermissionsAsyncService permissions() {
    return permissions;
  }

  public CompletableFuture<ModelList> list(int pageNo, int pageSize) {
    return list(pageNo, pageSize, null, RequestOptions.NONE);
  }

  public CompletableFuture<ModelList> list(
      int pageNo, int pageSize, String provider, RequestOptions options) {
    return AsyncFutures.supplyAsync(
        () -> {
          ModelList page = sync.list(pageNo, pageSize, provider, options);
          // Rebind async-only: a sync advance must refuse, not block a caller thread.
          return page.bindAsyncPagination(
              (no, size) -> list(no, size, provider, options), pageNo, pageSize);
        },
        executor);
  }

  public CompletableFuture<Model> get(String model) {
    return get(model, RequestOptions.NONE);
  }

  public CompletableFuture<Model> get(String model, RequestOptions options) {
    return get(model, false, options);
  }

  public CompletableFuture<Model> get(String model, boolean refresh, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.get(model, refresh, options), executor);
  }

  public CompletableFuture<ModelList> list(ModelsListParams params) {
    return list(params, RequestOptions.NONE);
  }

  public CompletableFuture<ModelList> list(ModelsListParams params, RequestOptions options) {
    return list(params, false, options);
  }

  public CompletableFuture<ModelList> list(
      ModelsListParams params, boolean refresh, RequestOptions options) {
    ModelsListParams p = params != null ? params : ModelsListParams.builder().build();
    int pageNo = p.getPageNo() == null ? 1 : p.getPageNo();
    int pageSize = p.getPageSize() == null ? 10 : p.getPageSize();
    return AsyncFutures.supplyAsync(
        () -> {
          ModelList page = sync.list(p, refresh, options);
          // Rebind async-only: a sync advance must refuse, not block a caller thread.
          return page.bindAsyncPagination(
              (no, size) -> list(p.toBuilder().pageNo(no).pageSize(size).build(), refresh, options),
              pageNo,
              pageSize);
        },
        executor);
  }

  public CompletableFuture<List<Model>> listAll(ModelsListParams params) {
    return listAll(params, RequestOptions.NONE);
  }

  public CompletableFuture<List<Model>> listAll(ModelsListParams params, RequestOptions options) {
    return listAll(params, false, options);
  }

  public CompletableFuture<List<Model>> listAll(
      ModelsListParams params, boolean refresh, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.listAll(params, refresh, options), executor);
  }

  public CompletableFuture<Boolean> isAvailable(String model) {
    return isAvailable(model, RequestOptions.NONE);
  }

  public CompletableFuture<Boolean> isAvailable(String model, RequestOptions options) {
    return isAvailable(model, false, options);
  }

  public CompletableFuture<Boolean> isAvailable(
      String model, boolean refresh, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.isAvailable(model, refresh, options), executor);
  }

  /** Async {@link ModelsService#findCatalogModel}; one catalog read for region discovery. */
  public CompletableFuture<Model> findCatalogModel(
      String model, Duration timeout, boolean refresh) {
    return AsyncFutures.supplyAsync(() -> sync.findCatalogModel(model, timeout, refresh), executor);
  }

  public Flowable<Model> iter(ModelsListParams params) {
    return iter(params, RequestOptions.NONE);
  }

  public Flowable<Model> iter(ModelsListParams params, RequestOptions options) {
    return iter(params, false, options);
  }

  /** Pages are pulled sequentially on the executor; cancelling the stream stops the walk. */
  public Flowable<Model> iter(ModelsListParams params, boolean refresh, RequestOptions options) {
    return Flowable.create(
        emitter ->
            executor.execute(
                () -> {
                  try {
                    Iterator<Model> it = sync.iter(params, refresh, options);
                    while (it.hasNext() && !emitter.isCancelled()) {
                      emitter.onNext(it.next());
                    }
                    if (!emitter.isCancelled()) {
                      emitter.onComplete();
                    }
                  } catch (Throwable t) {
                    if (!emitter.isCancelled()) {
                      emitter.onError(t);
                    }
                  }
                }),
        BackpressureStrategy.BUFFER);
  }
}
