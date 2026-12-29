// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.happyoyster;

import com.alibaba.dashscope.transport.HttpTransport;

/** HappyOyster world-model namespace: one facade per experience mode. */
public final class HappyOysterService {
  private final AdventureService adventure;
  private final DirectingService directing;
  private final ActingService acting;

  public HappyOysterService(HttpTransport transport) {
    this.adventure = new AdventureService(new HappyOysterCore(transport, "adventure"));
    this.directing = new DirectingService(new HappyOysterCore(transport, "directing"));
    this.acting = new ActingService(new HappyOysterCore(transport, "acting"));
  }

  /** Adventure mode: first/third-person exploration worlds. */
  public AdventureService adventure() {
    return adventure;
  }

  /** Directing mode: narrative worlds with simple/scriptlist creation and travel controls. */
  public DirectingService directing() {
    return directing;
  }

  /** Acting mode: role-play worlds with pause/resume/instruct controls. */
  public ActingService acting() {
    return acting;
  }
}
