// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.batchchat;

import com.alibaba.dashscope.transport.HttpTransport;

/**
 * Batch chat resource (spec §1.1, B4): queued synchronous discounted inference, single request,
 * non-streaming, on the dedicated batch gateway.
 */
public final class BatchChatService {
  private final BatchChatCompletionsService completions;

  public BatchChatService(HttpTransport transport) {
    this.completions = new BatchChatCompletionsService(transport);
  }

  public BatchChatCompletionsService completions() {
    return completions;
  }
}
