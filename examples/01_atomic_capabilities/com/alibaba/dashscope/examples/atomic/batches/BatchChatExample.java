// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.batches;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.examples.ExampleSupport;
import com.alibaba.dashscope.types.completions.ChatCompletion;
import com.alibaba.dashscope.types.completions.ChatCompletionCreateParams;
import com.alibaba.dashscope.types.messages.Message;
import java.util.Collections;

/**
 * Batch chat: one queued, non-streaming discounted chat completion on the dedicated batch gateway.
 * The call may hold the connection for a long time (default timeout 3600s).
 */
public final class BatchChatExample {
  private BatchChatExample() {}

  public static void main(String[] args) {
    try (DashScopeClient client = ExampleSupport.client()) {
      ChatCompletion completion =
          client
              .batchChat()
              .completions()
              .create(
                  ChatCompletionCreateParams.builder()
                      .model("qwen-plus")
                      .messages(Collections.singletonList(Message.user("用一句话介绍批量推理")))
                      .build());
      System.out.println(completion.outputText());
    }
  }
}
