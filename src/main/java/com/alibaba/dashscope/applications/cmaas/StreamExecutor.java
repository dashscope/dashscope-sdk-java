/*
 * Copyright (c) 2026 Alibaba Group and its affiliates
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.alibaba.dashscope.applications.cmaas;

import com.alibaba.dashscope.errors.ApiStatusException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Bounded thread pool for asynchronous stream/report workers.
 *
 * <p>Go spawns a goroutine per stream; goroutines are cheap. Java threads are not, so under high
 * concurrency (hundreds of concurrent streaming requests), unbounded {@code new Thread()} exhausts
 * memory and OS thread limits. This pool caps concurrency and applies fail-fast backpressure when
 * saturated, returning a clear {@link ApiStatusException} instead of degrading the process.
 */
final class StreamExecutor {

  static final int DEFAULT_MAX_STREAM_THREADS =
      Math.max(8, 2 * Runtime.getRuntime().availableProcessors());

  private final ThreadPoolExecutor pool;
  private final Set<Future<?>> active = ConcurrentHashMap.newKeySet();
  private final AtomicInteger seq = new AtomicInteger();

  StreamExecutor() {
    this(DEFAULT_MAX_STREAM_THREADS);
  }

  StreamExecutor(int maxThreads) {
    ThreadFactory factory =
        r -> {
          Thread t = new Thread(r, "cmaas-stream-" + seq.incrementAndGet());
          t.setDaemon(true);
          return t;
        };
    // core=max: threads are created eagerly (no queuing when idle workers
    // exist, avoiding spurious fail-fast races of SynchronousQueue). A small
    // bounded queue (= max) absorbs brief bursts; sustained overload still
    // fails fast via AbortPolicy instead of spawning unbounded threads.
    this.pool =
        new ThreadPoolExecutor(
            maxThreads,
            maxThreads,
            60L,
            TimeUnit.SECONDS,
            new java.util.concurrent.LinkedBlockingQueue<Runnable>(maxThreads),
            factory,
            new ThreadPoolExecutor.AbortPolicy());
    pool.allowCoreThreadTimeOut(true);
  }

  /**
   * Submits a stream worker. Throws {@link ApiStatusException} when the pool is saturated instead
   * of piling up unbounded threads.
   */
  void submit(Runnable task) {
    submit(task, () -> {});
  }

  Future<?> submit(Runnable task, Runnable cancelledBeforeStart) {
    java.util.concurrent.atomic.AtomicBoolean claimed =
        new java.util.concurrent.atomic.AtomicBoolean();
    FutureTask<Void> future =
        new FutureTask<Void>(
            () -> {
              if (claimed.compareAndSet(false, true)) {
                task.run();
              }
            },
            null) {
          @Override
          protected void done() {
            // Remove on completion/cancellation/failure so `active` tracks only live work;
            // otherwise every stream leaks its closure (session keys, chunk queue) until
            // client close.
            active.remove(this);
            // A cancelled queued task must free queue capacity immediately, even if all workers
            // are blocked in I/O. Otherwise repeated cancellation causes false overload.
            if (isCancelled()) pool.remove(this);
            if (isCancelled() && claimed.compareAndSet(false, true)) {
              cancelledBeforeStart.run();
            }
          }
        };
    active.add(future);
    try {
      pool.execute(future);
    } catch (java.util.concurrent.RejectedExecutionException e) {
      active.remove(future);
      throw CmaasErrors.of(
          "stream concurrency limit reached ("
              + pool.getMaximumPoolSize()
              + "); reduce concurrent streaming requests",
          e);
    }
    return future;
  }

  /** Cancels (interrupts) all in-flight stream workers. Idempotent. */
  void cancelAll() {
    for (Future<?> f : active) {
      f.cancel(true);
    }
    active.clear();
  }

  void shutdown() {
    cancelAll();
    pool.shutdownNow();
  }

  /**
   * Waits for submitted streams to exit after {@link #shutdown()}. Streams legitimately outlast a
   * single poll window, so keep polling until drained (or the waiting thread is interrupted).
   */
  void awaitTermination() {
    try {
      while (!pool.awaitTermination(1, java.util.concurrent.TimeUnit.MINUTES)) {
        // keep polling
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
