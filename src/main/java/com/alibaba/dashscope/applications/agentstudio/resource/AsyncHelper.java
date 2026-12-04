// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.resource;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Supplier;

/** Async plumbing for AgentStudio resources (validation failures and join-unwrapping). */
final class AsyncHelper {

  private AsyncHelper() {}

  /** Run a transport call on the common pool; transport errors surface via the future. */
  static <T> CompletableFuture<T> supplyAsync(Supplier<T> supplier) {
    return CompletableFuture.supplyAsync(supplier);
  }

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
