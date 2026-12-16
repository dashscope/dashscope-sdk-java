// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.jobs;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.types.common.Page;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledExecutorService;

/** Async read-only top-level task queries: fetch, list, and wait. */
public final class JobsQueryAsyncService {
  private final JobsAsyncService delegate;

  public JobsQueryAsyncService(JobsAsyncService delegate) {
    this.delegate = delegate;
  }

  public JobsQueryAsyncService(
      JobsService sync, Executor executor, ScheduledExecutorService scheduler) {
    this(new JobsAsyncService(sync, executor, scheduler));
  }

  public CompletableFuture<Job> fetch(String taskId) {
    return delegate.fetch(taskId, RequestOptions.NONE);
  }

  public CompletableFuture<Job> fetch(String taskId, RequestOptions options) {
    return delegate.fetch(taskId, options);
  }

  public CompletableFuture<Page<Job>> list() {
    return delegate.list(null, RequestOptions.NONE);
  }

  public CompletableFuture<Page<Job>> list(Map<String, String> query) {
    return delegate.list(query, RequestOptions.NONE);
  }

  public CompletableFuture<Page<Job>> list(Map<String, String> query, RequestOptions options) {
    return delegate.list(query, options);
  }

  public CompletableFuture<Job> wait(String taskId) {
    return delegate.wait(taskId, RequestOptions.NONE);
  }

  public CompletableFuture<Job> wait(String taskId, RequestOptions options) {
    return delegate.wait(taskId, options);
  }

  public CompletableFuture<Job> wait(String taskId, Duration waitTimeout, RequestOptions options) {
    return delegate.wait(taskId, waitTimeout, options);
  }

  /** Stop pending waits when the owning client closes, without cancelling the remote jobs. */
  public void close() {
    delegate.closeWaits();
  }
}
