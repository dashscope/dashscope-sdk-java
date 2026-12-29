// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.openai;

import com.alibaba.dashscope.transport.HttpTransport;

/** OpenAI-compatible {@code chat} resource group. */
public final class OpenAiChatService {
  private final OpenAiChatCompletionsService completions;

  public OpenAiChatService(HttpTransport transport) {
    this.completions = new OpenAiChatCompletionsService(transport);
  }

  public OpenAiChatCompletionsService completions() {
    return completions;
  }
}
