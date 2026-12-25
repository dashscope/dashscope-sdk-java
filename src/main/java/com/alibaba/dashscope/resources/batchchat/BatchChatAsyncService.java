// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.batchchat;

import java.util.concurrent.Executor;

/** Async variant of {@link BatchChatService}. */
public final class BatchChatAsyncService {
  private final BatchChatCompletionsAsyncService completions;

  public BatchChatAsyncService(BatchChatService sync, Executor executor) {
    this.completions = new BatchChatCompletionsAsyncService(sync.completions(), executor);
  }

  public BatchChatCompletionsAsyncService completions() {
    return completions;
  }
}
