// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.happyoyster;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.resources.AsyncFutures;
import com.alibaba.dashscope.types.happyoyster.DeleteWorldResult;
import com.alibaba.dashscope.types.happyoyster.DirectingWorldCreateParams;
import com.alibaba.dashscope.types.happyoyster.EndTravelParams;
import com.alibaba.dashscope.types.happyoyster.EndTravelResult;
import com.alibaba.dashscope.types.happyoyster.EnterTravelResult;
import com.alibaba.dashscope.types.happyoyster.InstructParams;
import com.alibaba.dashscope.types.happyoyster.InstructResult;
import com.alibaba.dashscope.types.happyoyster.RewindParams;
import com.alibaba.dashscope.types.happyoyster.RewindResult;
import com.alibaba.dashscope.types.happyoyster.TravelArtifacts;
import com.alibaba.dashscope.types.happyoyster.TravelControlResult;
import com.alibaba.dashscope.types.happyoyster.TravelListParams;
import com.alibaba.dashscope.types.happyoyster.TravelPage;
import com.alibaba.dashscope.types.happyoyster.TravelStatus;
import com.alibaba.dashscope.types.happyoyster.TravelTicket;
import com.alibaba.dashscope.types.happyoyster.UpdateScriptParams;
import com.alibaba.dashscope.types.happyoyster.UpdateScriptResult;
import com.alibaba.dashscope.types.happyoyster.WorldBuildStatus;
import com.alibaba.dashscope.types.happyoyster.WorldCreateResult;
import com.alibaba.dashscope.types.happyoyster.WorldDetail;
import com.alibaba.dashscope.types.happyoyster.WorldListParams;
import com.alibaba.dashscope.types.happyoyster.WorldPage;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledExecutorService;

/** Async twin of {@link DirectingService}; waitForWorldReady polls without blocking a thread. */
public final class DirectingAsyncService {
  private final DirectingService sync;
  private final Executor executor;
  private final WorldReadyWaiter waiter;

  DirectingAsyncService(
      DirectingService sync,
      HappyOysterCore core,
      Executor executor,
      ScheduledExecutorService scheduler) {
    this.sync = sync;
    this.executor = executor;
    this.waiter = new WorldReadyWaiter(core, executor, scheduler);
  }

  public CompletableFuture<WorldCreateResult> createWorld(DirectingWorldCreateParams params) {
    return createWorld(params, RequestOptions.NONE);
  }

  public CompletableFuture<WorldCreateResult> createWorld(
      DirectingWorldCreateParams params, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.createWorld(params, options), executor);
  }

  public CompletableFuture<WorldBuildStatus> getWorldBuildStatus(String encryptedWorldId) {
    return getWorldBuildStatus(encryptedWorldId, RequestOptions.NONE);
  }

  public CompletableFuture<WorldBuildStatus> getWorldBuildStatus(
      String encryptedWorldId, RequestOptions options) {
    return AsyncFutures.supplyAsync(
        () -> sync.getWorldBuildStatus(encryptedWorldId, options), executor);
  }

  public CompletableFuture<TravelTicket> getTicket(String encryptedWorldId) {
    return getTicket(encryptedWorldId, RequestOptions.NONE);
  }

  public CompletableFuture<TravelTicket> getTicket(
      String encryptedWorldId, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.getTicket(encryptedWorldId, options), executor);
  }

  public CompletableFuture<EnterTravelResult> enterTravel(String ticket) {
    return enterTravel(ticket, RequestOptions.NONE);
  }

  public CompletableFuture<EnterTravelResult> enterTravel(String ticket, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.enterTravel(ticket, options), executor);
  }

  public CompletableFuture<TravelStatus> getTravelStatus(String travelId) {
    return getTravelStatus(travelId, RequestOptions.NONE);
  }

  public CompletableFuture<TravelStatus> getTravelStatus(String travelId, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.getTravelStatus(travelId, options), executor);
  }

  public CompletableFuture<TravelStatus> getTravelStatus(
      String travelId, String clientStreamStatus, Long clientStreamStatusTimeMs) {
    return getTravelStatus(
        travelId, clientStreamStatus, clientStreamStatusTimeMs, RequestOptions.NONE);
  }

  public CompletableFuture<TravelStatus> getTravelStatus(
      String travelId,
      String clientStreamStatus,
      Long clientStreamStatusTimeMs,
      RequestOptions options) {
    return AsyncFutures.supplyAsync(
        () -> sync.getTravelStatus(travelId, clientStreamStatus, clientStreamStatusTimeMs, options),
        executor);
  }

  public CompletableFuture<EndTravelResult> endTravel(String travelId) {
    return endTravel(travelId, RequestOptions.NONE);
  }

  public CompletableFuture<EndTravelResult> endTravel(String travelId, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.endTravel(travelId, options), executor);
  }

  public CompletableFuture<EndTravelResult> endTravel(EndTravelParams params) {
    return endTravel(params, RequestOptions.NONE);
  }

  public CompletableFuture<EndTravelResult> endTravel(
      EndTravelParams params, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.endTravel(params, options), executor);
  }

  public CompletableFuture<WorldDetail> getWorld(String encryptedWorldId) {
    return getWorld(encryptedWorldId, RequestOptions.NONE);
  }

  public CompletableFuture<WorldDetail> getWorld(String encryptedWorldId, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.getWorld(encryptedWorldId, options), executor);
  }

  public CompletableFuture<WorldPage> listWorlds(WorldListParams params) {
    return listWorlds(params, RequestOptions.NONE);
  }

  public CompletableFuture<WorldPage> listWorlds(WorldListParams params, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.listWorlds(params, options), executor);
  }

  public CompletableFuture<DeleteWorldResult> deleteWorld(String encryptedWorldId) {
    return deleteWorld(encryptedWorldId, RequestOptions.NONE);
  }

  public CompletableFuture<DeleteWorldResult> deleteWorld(
      String encryptedWorldId, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.deleteWorld(encryptedWorldId, options), executor);
  }

  public CompletableFuture<TravelPage> listTravels(TravelListParams params) {
    return listTravels(params, RequestOptions.NONE);
  }

  public CompletableFuture<TravelPage> listTravels(
      TravelListParams params, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.listTravels(params, options), executor);
  }

  public CompletableFuture<TravelArtifacts> getTravelArtifacts(String travelId) {
    return getTravelArtifacts(travelId, RequestOptions.NONE);
  }

  public CompletableFuture<TravelArtifacts> getTravelArtifacts(
      String travelId, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.getTravelArtifacts(travelId, options), executor);
  }

  public CompletableFuture<TravelControlResult> pauseTravel(String travelId) {
    return pauseTravel(travelId, RequestOptions.NONE);
  }

  public CompletableFuture<TravelControlResult> pauseTravel(
      String travelId, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.pauseTravel(travelId, options), executor);
  }

  public CompletableFuture<TravelControlResult> resumeTravel(String travelId) {
    return resumeTravel(travelId, RequestOptions.NONE);
  }

  public CompletableFuture<TravelControlResult> resumeTravel(
      String travelId, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.resumeTravel(travelId, options), executor);
  }

  public CompletableFuture<RewindResult> rewindTravel(RewindParams params) {
    return rewindTravel(params, RequestOptions.NONE);
  }

  public CompletableFuture<RewindResult> rewindTravel(RewindParams params, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.rewindTravel(params, options), executor);
  }

  public CompletableFuture<InstructResult> sendInstruct(String travelId, String content) {
    return sendInstruct(travelId, content, RequestOptions.NONE);
  }

  public CompletableFuture<InstructResult> sendInstruct(
      String travelId, String content, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.sendInstruct(travelId, content, options), executor);
  }

  public CompletableFuture<InstructResult> sendInstruct(InstructParams params) {
    return sendInstruct(params, RequestOptions.NONE);
  }

  public CompletableFuture<InstructResult> sendInstruct(
      InstructParams params, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.sendInstruct(params, options), executor);
  }

  public CompletableFuture<UpdateScriptResult> updateScript(UpdateScriptParams params) {
    return updateScript(params, RequestOptions.NONE);
  }

  public CompletableFuture<UpdateScriptResult> updateScript(
      UpdateScriptParams params, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.updateScript(params, options), executor);
  }

  public CompletableFuture<WorldBuildStatus> waitForWorldReady(String encryptedWorldId) {
    return waiter.wait(encryptedWorldId, null, null, RequestOptions.NONE);
  }

  public CompletableFuture<WorldBuildStatus> waitForWorldReady(
      String encryptedWorldId, RequestOptions options) {
    return waiter.wait(encryptedWorldId, null, null, options);
  }

  public CompletableFuture<WorldBuildStatus> waitForWorldReady(
      String encryptedWorldId, Duration interval, Duration timeout) {
    return waiter.wait(encryptedWorldId, interval, timeout, RequestOptions.NONE);
  }

  public CompletableFuture<WorldBuildStatus> waitForWorldReady(
      String encryptedWorldId, Duration interval, Duration timeout, RequestOptions options) {
    return waiter.wait(encryptedWorldId, interval, timeout, options);
  }

  void close() {
    waiter.close();
  }
}
