// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.resource;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/** Async plumbing for AgentStudio resources (validation failures and join-unwrapping). */
final class AsyncHelper {

  private AsyncHelper() {}

  static <T> CompletableFuture<T> failedFuture(Throwable ex) {
    CompletableFuture<T> f = new CompletableFuture<>();
    f.completeExceptionally(AgentStudioErrors.translate(ex));
    return f;
  }

  static <T> T joinAndUnwrap(CompletableFuture<T> future) {
    try {
      return future.join();
    } catch (CompletionException e) {
      throw AgentStudioErrors.translate(e.getCause());
    }
  }
}
