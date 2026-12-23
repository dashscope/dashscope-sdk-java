// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.transport.ws;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class ListenerDeliveryTest {
  private static final Duration WAIT = Duration.ofSeconds(3);
  private final List<Fixture> fixtures = new ArrayList<>();

  private static WsConnectionInfo info() {
    return new WsConnectionInfo(
        new Response.Builder()
            .request(new Request.Builder().url("https://example.com/ws?secret=hidden").build())
            .protocol(Protocol.HTTP_1_1)
            .code(101)
            .message("Switching Protocols")
            .header("x-request-id", "upgrade-id")
            .build(),
        Duration.ofMillis(12));
  }

  private final class Fixture {
    final List<String> events = new CopyOnWriteArrayList<>();
    final List<Thread> threads = new CopyOnWriteArrayList<>();
    final AtomicReference<Throwable> cause = new AtomicReference<>();
    final AtomicReference<WsConnectionInfo> connectedInfo = new AtomicReference<>();
    final AtomicInteger closes = new AtomicInteger();
    Consumer<WsConnectionInfo> connected = ignored -> {};
    Runnable complete = () -> {};
    Consumer<Throwable> error = ignored -> {};
    Runnable close = () -> {};
    final ListenerDelivery delivery =
        new ListenerDelivery(
            "listener-test-receiver",
            metadata -> {
              record("connected");
              connectedInfo.set(metadata);
              connected.accept(metadata);
            },
            () -> {
              record("complete");
              complete.run();
            },
            failure -> {
              record("error");
              cause.set(failure);
              error.accept(failure);
            },
            () -> {
              closes.incrementAndGet();
              close.run();
            });

    Fixture() {
      fixtures.add(this);
    }

    void record(String event) {
      events.add(event);
      threads.add(Thread.currentThread());
    }

    void data(String value) {
      delivery.dispatch(() -> record(value));
    }

    void finished() {
      assertTrue(delivery.awaitCompletion(WAIT), "receiver/cleanup did not finish");
    }
  }

  @AfterEach
  void stopReceivers() {
    for (Fixture fixture : fixtures) {
      fixture.delivery.cancel();
      assertTrue(fixture.delivery.awaitCompletion(WAIT), "receiver leaked");
    }
  }

  private static void await(CountDownLatch latch) {
    try {
      if (!latch.await(10, TimeUnit.SECONDS)) {
        throw new AssertionError("gate was not released");
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new AssertionError("receiver was unexpectedly interrupted", e);
    }
  }

  private static void entered(CountDownLatch latch) throws InterruptedException {
    assertTrue(latch.await(3, TimeUnit.SECONDS), "receiver never entered callback");
  }

  @Test
  void connectedPrecedesSynchronousDataAndCompleteOnOneNonCallerThread() {
    Fixture f = new Fixture();
    WsConnectionInfo metadata = info();
    AtomicReference<Thread> receiveThread = new AtomicReference<>();
    f.delivery.start(
        metadata,
        () -> {
          receiveThread.set(Thread.currentThread());
          f.data("first");
          f.record("after-first-dispatch");
          f.data("second");
        });
    f.finished();
    assertEquals(
        Arrays.asList("connected", "first", "after-first-dispatch", "second", "complete"),
        f.events);
    assertSame(metadata, f.connectedInfo.get());
    assertNotSame(Thread.currentThread(), receiveThread.get());
    for (Thread thread : f.threads) {
      assertSame(receiveThread.get(), thread);
      assertEquals("listener-test-receiver", thread.getName());
    }
    assertNull(f.cause.get());
    assertEquals(0, f.closes.get());
  }

  @Test
  void connectedCallbackFailureSkipsReceiveLoopAndCleansBeforeError() {
    Fixture f = new Fixture();
    IllegalStateException failure = new IllegalStateException("connected callback");
    AtomicBoolean received = new AtomicBoolean();
    AtomicInteger closesAtError = new AtomicInteger();
    f.connected =
        ignored -> {
          throw failure;
        };
    f.error = ignored -> closesAtError.set(f.closes.get());
    f.delivery.start(info(), () -> received.set(true));
    f.finished();
    assertFalse(received.get());
    assertEquals(Arrays.asList("connected", "error"), f.events);
    assertSame(failure, f.cause.get());
    assertEquals(1, closesAtError.get());
    assertSame(f.threads.get(0), f.threads.get(1));
  }

  @Test
  void dataCallbackFailureStopsLaterResultsAndCompletesCleanup() {
    Fixture f = new Fixture();
    AssertionError failure = new AssertionError("data callback");
    f.delivery.start(
        info(),
        () -> {
          f.delivery.dispatch(
              () -> {
                f.record("data");
                throw failure;
              });
          f.data("must-not-run");
        });
    f.finished();
    assertEquals(Arrays.asList("connected", "data", "error"), f.events);
    assertSame(failure, f.cause.get());
    assertEquals(1, f.closes.get());
    for (Thread thread : f.threads) {
      assertSame(f.threads.get(0), thread);
    }
  }

  @Test
  void caughtDispatchExceptionStillFailsDelivery() {
    Fixture f = new Fixture();
    RuntimeException failure = new RuntimeException("caught by consuming loop");
    f.delivery.start(
        info(),
        () -> {
          try {
            f.delivery.dispatch(
                () -> {
                  throw failure;
                });
          } catch (RuntimeException ignored) {
            // A resource may map receive-loop exceptions; the first listener failure must survive.
          }
          f.data("must-not-run");
        });
    f.finished();
    assertSame(failure, f.cause.get());
    assertEquals(Arrays.asList("connected", "error"), f.events);
    assertEquals(1, f.closes.get());
  }

  @Test
  void receiveLoopFailureIsDeliveredExactlyOnce() {
    Fixture f = new Fixture();
    RuntimeException failure = new RuntimeException("receive failed");
    f.delivery.start(
        info(),
        () -> {
          throw failure;
        });
    f.finished();
    f.delivery.fail(new RuntimeException("late failure"));
    f.delivery.cancel();
    assertEquals(Arrays.asList("connected", "error"), f.events);
    assertSame(failure, f.cause.get());
    assertEquals(1, f.closes.get());
  }

  @Test
  void completeCallbackExceptionDoesNotProduceRecursiveError() {
    Fixture f = new Fixture();
    f.complete =
        () -> {
          throw new AssertionError("terminal callback secret");
        };
    f.delivery.start(info(), () -> {});
    f.finished();
    f.delivery.fail(new RuntimeException("too late"));
    assertEquals(Arrays.asList("connected", "complete"), f.events);
    assertNull(f.cause.get());
    assertEquals(1, f.closes.get(), "terminal callback failure must still clean the connection");
  }

  @Test
  void errorCallbackAndCleanupExceptionsDoNotReNotifyOrLeakCompletion() {
    Fixture f = new Fixture();
    RuntimeException failure = new RuntimeException("original");
    f.error =
        ignored -> {
          throw new AssertionError("terminal secret");
        };
    f.close =
        () -> {
          throw new AssertionError("cleanup secret");
        };
    f.delivery.fail(failure);
    f.finished();
    f.delivery.fail(new RuntimeException("again"));
    assertEquals(Arrays.asList("error"), f.events);
    assertSame(failure, f.cause.get());
    assertEquals(1, f.closes.get());
    assertNotSame(Thread.currentThread(), f.threads.get(0));
  }

  @Test
  void failureBeforeStartIsAsynchronousAndCancellationInCleanupDoesNotHideError() {
    Fixture f = new Fixture();
    RuntimeException failure = new RuntimeException("handshake rejected");
    f.close = f.delivery::cancel;
    f.delivery.fail(failure);
    f.delivery.start(info(), () -> f.data("must-not-run"));
    f.finished();
    assertEquals(Arrays.asList("error"), f.events);
    assertSame(failure, f.cause.get());
    assertEquals(1, f.closes.get());
    assertNotSame(Thread.currentThread(), f.threads.get(0));
  }

  @Test
  void externalFailureCannotNotifyErrorConcurrentlyWithActiveDataCallback() throws Exception {
    Fixture f = new Fixture();
    CountDownLatch active = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    RuntimeException first = new RuntimeException("first failure");
    f.close = f.delivery::cancel;
    f.delivery.start(
        info(),
        () -> {
          f.delivery.dispatch(
              () -> {
                f.record("data");
                active.countDown();
                await(release);
              });
          f.data("must-not-run");
        });
    try {
      entered(active);
      f.delivery.fail(first);
      f.delivery.fail(new RuntimeException("second failure"));
      assertEquals(Arrays.asList("connected", "data"), f.events);
      assertFalse(f.delivery.awaitCompletion(Duration.ofMillis(20)));
    } finally {
      release.countDown();
    }
    f.finished();
    assertEquals(Arrays.asList("connected", "data", "error"), f.events);
    assertSame(first, f.cause.get());
    assertEquals(1, f.closes.get());
    assertSame(f.threads.get(1), f.threads.get(2));
  }

  @Test
  void failureCleanupWakesBlockedReceiverWithoutInterruptingIt() throws Exception {
    Fixture f = new Fixture();
    CountDownLatch receiving = new CountDownLatch(1);
    CountDownLatch closed = new CountDownLatch(1);
    AtomicBoolean interrupted = new AtomicBoolean();
    f.close =
        () -> {
          f.delivery.cancel();
          closed.countDown();
        };
    f.delivery.start(
        info(),
        () -> {
          receiving.countDown();
          await(closed);
          interrupted.set(Thread.currentThread().isInterrupted());
        });
    entered(receiving);
    RuntimeException failure = new RuntimeException("upstream failure");
    f.delivery.fail(failure);
    f.finished();
    assertFalse(interrupted.get());
    assertSame(failure, f.cause.get());
    assertEquals(Arrays.asList("connected", "error"), f.events);
  }

  @Test
  void completionWaitsForExternalFailureCleanupToActuallyReturn() throws Exception {
    Fixture f = new Fixture();
    CountDownLatch receiving = new CountDownLatch(1);
    CountDownLatch closed = new CountDownLatch(1);
    CountDownLatch cleanupEntered = new CountDownLatch(1);
    CountDownLatch releaseCleanup = new CountDownLatch(1);
    AtomicBoolean cleaned = new AtomicBoolean();
    f.close =
        () -> {
          closed.countDown();
          cleanupEntered.countDown();
          await(releaseCleanup);
          cleaned.set(true);
        };
    f.delivery.start(
        info(),
        () -> {
          receiving.countDown();
          await(closed);
        });
    entered(receiving);
    Thread failing =
        new Thread(() -> f.delivery.fail(new RuntimeException("failure")), "failure-caller");
    failing.start();
    try {
      entered(cleanupEntered);
      assertFalse(f.delivery.awaitCompletion(Duration.ofMillis(20)));
      assertFalse(cleaned.get());
      assertEquals(Arrays.asList("connected"), f.events);
    } finally {
      releaseCleanup.countDown();
      failing.join(3000);
    }
    assertFalse(failing.isAlive());
    f.finished();
    assertTrue(cleaned.get());
    assertEquals(Arrays.asList("connected", "error"), f.events);
  }

  @Test
  void cancelBeforeStartSuppressesAllCallbacksAndLaterFailure() {
    Fixture f = new Fixture();
    f.delivery.cancel();
    f.finished();
    f.delivery.start(info(), () -> f.data("must-not-run"));
    f.delivery.fail(new RuntimeException("close-induced failure"));
    f.finished();
    assertTrue(f.events.isEmpty());
    assertEquals(0, f.closes.get());
  }

  @Test
  void connectedCallbackCanCancelWithoutSelfInterruptOrStartingReceiveLoop() {
    Fixture f = new Fixture();
    AtomicBoolean interrupted = new AtomicBoolean();
    AtomicBoolean received = new AtomicBoolean();
    f.connected =
        ignored -> {
          f.delivery.cancel();
          interrupted.set(Thread.currentThread().isInterrupted());
        };
    f.delivery.start(info(), () -> received.set(true));
    f.finished();
    assertEquals(Arrays.asList("connected"), f.events);
    assertFalse(received.get());
    assertFalse(interrupted.get());
  }

  @Test
  void cancellationDuringCallbackDoesNotWaitUnderLockOrFinishPrematurely() throws Exception {
    Fixture f = new Fixture();
    CountDownLatch active = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    CountDownLatch canceled = new CountDownLatch(1);
    f.delivery.start(
        info(),
        () -> {
          f.delivery.dispatch(
              () -> {
                f.record("data");
                active.countDown();
                await(release);
              });
          f.data("must-not-run");
        });
    Thread canceler =
        new Thread(
            () -> {
              f.delivery.cancel();
              canceled.countDown();
            });
    try {
      entered(active);
      canceler.start();
      entered(canceled);
      assertFalse(f.delivery.awaitCompletion(Duration.ofMillis(20)));
      assertEquals(Arrays.asList("connected", "data"), f.events);
    } finally {
      release.countDown();
      canceler.join(3000);
    }
    f.finished();
    assertEquals(Arrays.asList("connected", "data"), f.events);
    assertEquals(0, f.closes.get());
    assertNull(f.cause.get());
  }

  @Test
  void resultCallbackCanCancelAndSuppressFollowingDataAndSuccess() {
    Fixture f = new Fixture();
    AtomicBoolean interrupted = new AtomicBoolean();
    f.delivery.start(
        info(),
        () -> {
          f.delivery.dispatch(
              () -> {
                f.record("data");
                f.delivery.cancel();
                interrupted.set(Thread.currentThread().isInterrupted());
              });
          f.data("must-not-run");
        });
    f.finished();
    assertEquals(Arrays.asList("connected", "data"), f.events);
    assertFalse(interrupted.get());
  }

  @Test
  void awaitTimesOutUntilTerminalCallbackReturns() throws Exception {
    Fixture f = new Fixture();
    CountDownLatch completing = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    assertFalse(f.delivery.awaitCompletion(Duration.ZERO));
    f.complete =
        () -> {
          completing.countDown();
          await(release);
        };
    f.delivery.start(info(), () -> {});
    try {
      entered(completing);
      assertFalse(f.delivery.awaitCompletion(Duration.ofMillis(20)));
      f.delivery.cancel();
      assertFalse(f.delivery.awaitCompletion(Duration.ZERO));
    } finally {
      release.countDown();
    }
    f.finished();
    assertEquals(Arrays.asList("connected", "complete"), f.events);
  }

  @Test
  void callbackCannotAwaitItsOwnCompletion() {
    Fixture f = new Fixture();
    AtomicReference<Throwable> rejected = new AtomicReference<>();
    f.connected =
        ignored -> {
          try {
            f.delivery.awaitCompletion(Duration.ZERO);
          } catch (Throwable failure) {
            rejected.set(failure);
          }
        };
    f.delivery.start(info(), () -> {});
    f.finished();
    assertTrue(rejected.get() instanceof IllegalStateException);
    assertNull(f.cause.get());
    assertEquals(Arrays.asList("connected", "complete"), f.events);
  }

  @Test
  void cancellationDuringConnectedCallbackSuppressesReceiveLoopAndTerminal() throws Exception {
    Fixture f = new Fixture();
    CountDownLatch connecting = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    AtomicBoolean received = new AtomicBoolean();
    f.connected =
        ignored -> {
          connecting.countDown();
          await(release);
        };
    f.delivery.start(info(), () -> received.set(true));
    try {
      entered(connecting);
      f.delivery.cancel();
      assertFalse(f.delivery.awaitCompletion(Duration.ZERO));
    } finally {
      release.countDown();
    }
    f.finished();
    assertFalse(received.get());
    assertEquals(Arrays.asList("connected"), f.events);
  }

  @Test
  void errorCallbackMustReturnBeforeCompletionEvenWhenItCancels() throws Exception {
    Fixture f = new Fixture();
    CountDownLatch notifying = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    f.error =
        ignored -> {
          f.delivery.cancel();
          notifying.countDown();
          await(release);
        };
    f.delivery.fail(new RuntimeException("failure"));
    try {
      entered(notifying);
      assertFalse(f.delivery.awaitCompletion(Duration.ofMillis(20)));
    } finally {
      release.countDown();
    }
    f.finished();
    assertEquals(Arrays.asList("error"), f.events);
    assertEquals(1, f.closes.get());
  }

  @Test
  void startingTwiceWhileReceivingCannotCreateASecondWorker() throws Exception {
    Fixture f = new Fixture();
    CountDownLatch receiving = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    f.delivery.start(
        info(),
        () -> {
          receiving.countDown();
          await(release);
        });
    try {
      entered(receiving);
      assertThrows(
          IllegalStateException.class, () -> f.delivery.start(info(), () -> f.data("second-loop")));
    } finally {
      release.countDown();
    }
    f.finished();
    assertEquals(Arrays.asList("connected", "complete"), f.events);
  }

  @Test
  void dispatchFromNonReceiverThreadIsRejectedWithoutCallingListener() {
    Fixture f = new Fixture();
    assertThrows(IllegalStateException.class, () -> f.delivery.dispatch(() -> f.record("bad")));
    assertTrue(f.events.isEmpty());
  }

  @Test
  void interruptedAwaitPreservesCallerInterruptAndDoesNotCancelReceiver() throws Exception {
    Fixture f = new Fixture();
    CountDownLatch receiving = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    f.delivery.start(
        info(),
        () -> {
          receiving.countDown();
          await(release);
        });
    AtomicBoolean returned = new AtomicBoolean(true);
    AtomicBoolean interrupted = new AtomicBoolean();
    Thread waiter =
        new Thread(
            () -> {
              Thread.currentThread().interrupt();
              returned.set(f.delivery.awaitCompletion(WAIT));
              interrupted.set(Thread.currentThread().isInterrupted());
            });
    try {
      entered(receiving);
      waiter.start();
      waiter.join(3000);
      assertFalse(waiter.isAlive());
      assertFalse(returned.get());
      assertTrue(interrupted.get());
      assertEquals(Arrays.asList("connected"), f.events);
    } finally {
      release.countDown();
    }
    f.finished();
    assertEquals(Arrays.asList("connected", "complete"), f.events);
  }
}
