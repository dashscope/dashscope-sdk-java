// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.openai;

import java.util.concurrent.Executor;

/** Async variant of {@link OpenAiChatService}. */
public final class OpenAiChatAsyncService {
  private final OpenAiChatCompletionsAsyncService completions;

  public OpenAiChatAsyncService(OpenAiChatService sync, Executor executor) {
    this.completions = new OpenAiChatCompletionsAsyncService(sync.completions(), executor);
  }

  public OpenAiChatCompletionsAsyncService completions() {
    return completions;
  }
}
