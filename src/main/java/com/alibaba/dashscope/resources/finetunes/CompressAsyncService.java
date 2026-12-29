// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.finetunes;

import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledExecutorService;

/** Async variant of {@link CompressService}. */
public final class CompressAsyncService {
  private final CompressTemplatesAsyncService templates;
  private final CompressJobsAsyncService jobs;

  public CompressAsyncService(
      CompressService sync, Executor executor, ScheduledExecutorService scheduler) {
    this.templates = new CompressTemplatesAsyncService(sync.templates(), executor);
    this.jobs = new CompressJobsAsyncService(sync.jobs(), executor, scheduler);
  }

  public CompressTemplatesAsyncService templates() {
    return templates;
  }

  public CompressJobsAsyncService jobs() {
    return jobs;
  }

  /** Fails in-flight wait futures; invoked by the client's close(). */
  public void close() {
    jobs.close();
  }
}
