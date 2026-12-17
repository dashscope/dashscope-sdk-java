// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.happyoyster;

import com.alibaba.dashscope.transport.HttpTransport;
import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledExecutorService;

/** Async HappyOyster namespace; close() stops in-flight world-ready waits. */
public final class HappyOysterAsyncService {
  private final AdventureAsyncService adventure;
  private final DirectingAsyncService directing;
  private final ActingAsyncService acting;

  public HappyOysterAsyncService(
      HttpTransport transport, Executor executor, ScheduledExecutorService scheduler) {
    HappyOysterCore core = new HappyOysterCore(transport, "adventure");
    this.adventure =
        new AdventureAsyncService(new AdventureService(core), core, executor, scheduler);
    HappyOysterCore directingCore = new HappyOysterCore(transport, "directing");
    this.directing =
        new DirectingAsyncService(
            new DirectingService(directingCore), directingCore, executor, scheduler);
    HappyOysterCore actingCore = new HappyOysterCore(transport, "acting");
    this.acting =
        new ActingAsyncService(new ActingService(actingCore), actingCore, executor, scheduler);
  }

  public AdventureAsyncService adventure() {
    return adventure;
  }

  /** Directing mode: narrative worlds with simple/scriptlist creation and travel controls. */
  public DirectingAsyncService directing() {
    return directing;
  }

  /** Acting mode: role-play worlds with pause/resume/instruct controls. */
  public ActingAsyncService acting() {
    return acting;
  }

  /** Fails in-flight waitForWorldReady futures; invoked by the client's close(). */
  public void close() {
    adventure.close();
    directing.close();
    acting.close();
  }
}
