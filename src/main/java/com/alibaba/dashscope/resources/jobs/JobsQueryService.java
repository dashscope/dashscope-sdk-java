// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.jobs;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.types.common.Page;
import java.time.Duration;
import java.util.Map;

/** Read-only top-level task queries: fetch, list, and wait. */
public final class JobsQueryService {
  private final JobsService delegate;

  public JobsQueryService(JobsService delegate) {
    this.delegate = delegate;
  }

  public Job fetch(String taskId) {
    return delegate.fetch(taskId, RequestOptions.NONE);
  }

  public Job fetch(String taskId, RequestOptions options) {
    return delegate.fetch(taskId, options);
  }

  public Page<Job> list() {
    return delegate.list(null, RequestOptions.NONE);
  }

  public Page<Job> list(Map<String, String> query) {
    return delegate.list(query, RequestOptions.NONE);
  }

  public Page<Job> list(Map<String, String> query, RequestOptions options) {
    return delegate.list(query, options);
  }

  public Job wait(String taskId) {
    return delegate.wait(taskId, RequestOptions.NONE);
  }

  public Job wait(String taskId, RequestOptions options) {
    return delegate.wait(taskId, options);
  }

  public Job wait(String taskId, Duration waitTimeout, RequestOptions options) {
    return delegate.wait(taskId, waitTimeout, options);
  }
}
