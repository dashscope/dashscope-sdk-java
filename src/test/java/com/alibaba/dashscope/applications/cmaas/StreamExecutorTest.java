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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.alibaba.dashscope.errors.ApiStatusException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Verifies {@link StreamExecutor} bounds concurrency and applies fail-fast backpressure instead of
 * spawning unbounded threads under load.
 */
public class StreamExecutorTest {

  @Test
  public void rejectsWhenPoolSaturated() throws Exception {
    int max = 3;
    StreamExecutor exec = new StreamExecutor(max);
    CountDownLatch hold = new CountDownLatch(1);
    CountDownLatch started = new CountDownLatch(max);
    AtomicInteger ran = new AtomicInteger();
    try {
      // Fill all workers (max) plus the bounded queue (max), then the next
      // submit must fail fast.
      int fill = max + max; // workers + queue capacity
      for (int i = 0; i < fill; i++) {
        final int idx = i;
        exec.submit(
            () -> {
              if (idx < max) {
                started.countDown();
              }
              ran.incrementAndGet();
              try {
                hold.await();
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
              }
            });
      }
      assertTrue(started.await(2, TimeUnit.SECONDS), "all workers should start");

      // pool + queue saturated: next submit must fail fast.
      try {
        exec.submit(() -> {});
        fail("expected fail-fast rejection when pool saturated");
      } catch (ApiStatusException expected) {
        assertTrue(
            expected.getMessage().contains("concurrency limit reached"),
            "message should mention concurrency limit: " + expected.getMessage());
      }
      assertEquals(
          max, ran.get(), "only running workers increment ran; queued tasks have not started");
    } finally {
      hold.countDown();
      exec.shutdown();
    }
  }

  @Test
  public void runsTasksAndReclaimsIdleThreads() throws Exception {
    StreamExecutor exec = new StreamExecutor(2);
    AtomicInteger count = new AtomicInteger();
    // Submit sequentially: with a SynchronousQueue the pool is fail-fast, so
    // we wait for each task to finish before submitting the next. This also
    // verifies that idle worker threads are reused rather than re-created.
    for (int i = 0; i < 10; i++) {
      CountDownLatch done = new CountDownLatch(1);
      exec.submit(
          () -> {
            count.incrementAndGet();
            done.countDown();
          });
      assertTrue(done.await(2, TimeUnit.SECONDS), "task " + i + " should complete");
    }
    assertEquals(10, count.get());
    exec.shutdown();
  }

  @Test
  public void completedTasksAreDroppedFromActiveSet() throws Exception {
    StreamExecutor exec = new StreamExecutor(2);
    try {
      for (int i = 0; i < 20; i++) {
        CountDownLatch done = new CountDownLatch(1);
        exec.submit(done::countDown);
        assertTrue(done.await(2, TimeUnit.SECONDS), "task " + i + " should complete");
      }
      // done() removal runs on the worker right after the task body; poll briefly.
      java.util.Set<?> active = activeSet(exec);
      long deadline = System.currentTimeMillis() + 2_000;
      while (!active.isEmpty() && System.currentTimeMillis() < deadline) {
        Thread.sleep(10);
      }
      assertTrue(
          active.isEmpty(),
          "completed tasks must be removed from the active set, got " + active.size());
    } finally {
      exec.shutdown();
    }
  }

  private static java.util.Set<?> activeSet(StreamExecutor exec) throws Exception {
    java.lang.reflect.Field f = StreamExecutor.class.getDeclaredField("active");
    f.setAccessible(true);
    return (java.util.Set<?>) f.get(exec);
  }

  @Test
  public void cancellingQueuedTasksRunsCleanupOnceWithoutRunningWorker() throws Exception {
    StreamExecutor executor = new StreamExecutor(1);
    CountDownLatch started = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    AtomicInteger cleaned = new AtomicInteger();
    AtomicInteger ran = new AtomicInteger();
    try {
      executor.submit(
          () -> {
            started.countDown();
            try {
              release.await();
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            }
          });
      assertTrue(started.await(2, TimeUnit.SECONDS));
      java.util.concurrent.Future<?> queued =
          executor.submit(ran::incrementAndGet, cleaned::incrementAndGet);
      queued.cancel(true);
      queued.cancel(true);
      assertEquals(1, cleaned.get());
      assertEquals(0, ran.get());
    } finally {
      release.countDown();
      executor.shutdown();
      executor.awaitTermination();
    }
  }

  @Test
  public void cancellationRacingWorkerStartClaimsCleanupExactlyOnce() throws Exception {
    StreamExecutor executor = new StreamExecutor(1);
    try {
      for (int i = 0; i < 50; i++) {
        AtomicInteger cleaned = new AtomicInteger();
        CountDownLatch done = new CountDownLatch(1);
        Runnable cleanup =
            () -> {
              cleaned.incrementAndGet();
              done.countDown();
            };
        java.util.concurrent.Future<?> future =
            executor.submit(
                () -> {
                  try {
                    Thread.yield();
                  } finally {
                    cleanup.run();
                  }
                },
                cleanup);
        future.cancel(true);
        assertTrue(done.await(2, TimeUnit.SECONDS));
        assertEquals(1, cleaned.get());
      }
    } finally {
      executor.shutdown();
      executor.awaitTermination();
    }
  }
}
