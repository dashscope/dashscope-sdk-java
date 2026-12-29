// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.messages;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.examples.ExampleSupport;
import com.alibaba.dashscope.resources.messages.MessagesStream;
import com.alibaba.dashscope.types.messages.AnthropicMessage;
import com.alibaba.dashscope.types.messages.MessageCreateParams;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Anthropic Messages SSE: text deltas, then client-side aggregation into the final message. */
public final class MessagesStreaming {
  public static void main(String[] args) {
    Map<String, Object> message = new LinkedHashMap<>();
    message.put("role", "user");
    message.put("content", "Say hello.");
    MessageCreateParams params =
        MessageCreateParams.builder()
            .model("qwen-plus")
            .maxTokens(1024)
            .messages(Collections.singletonList(message))
            .build();
    try (DashScopeClient client = ExampleSupport.client()) {
      try (MessagesStream stream = client.messages().createStreaming(params)) {
        for (String delta : stream.textStream()) {
          System.out.print(delta);
        }
        System.out.println();
      }
      try (MessagesStream stream = client.messages().createStreaming(params)) {
        AnthropicMessage finalMessage = stream.getFinalMessage();
        System.out.println("final: " + finalMessage.text());
        System.out.println(
            "usage: in="
                + finalMessage.getUsage().getInputTokens()
                + " out="
                + finalMessage.getUsage().getOutputTokens());
      }
    }
  }
}
