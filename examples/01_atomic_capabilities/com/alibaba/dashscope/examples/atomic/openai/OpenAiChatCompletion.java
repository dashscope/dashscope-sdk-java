// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.openai;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.examples.ExampleSupport;
import com.alibaba.dashscope.types.completions.ChatCompletion;
import com.alibaba.dashscope.types.completions.ChatCompletionCreateParams;
import com.alibaba.dashscope.types.messages.Message;
import java.util.Collections;

/**
 * OpenAI-compatible chat: one non-streaming create via client.openai(). The request body is flat
 * (model/messages/... at top level, no input/parameters envelope); the response reuses the native
 * chat types. For SSE streaming use createStreaming(...) inside try-with-resources.
 */
public final class OpenAiChatCompletion {

  public static void main(String[] args) throws Exception {
    String model = System.getenv().getOrDefault("DASHSCOPE_MODEL", "qwen-plus");
    String prompt = System.getenv().getOrDefault("DASHSCOPE_PROMPT", "用一句话介绍杭州");

    try (DashScopeClient client = ExampleSupport.client()) {
      ChatCompletion resp =
          client
              .openai()
              .chat()
              .completions()
              .create(
                  ChatCompletionCreateParams.builder()
                      .model(model)
                      .messages(Collections.singletonList(Message.user(prompt)))
                      .build());
      System.out.println("answer: " + resp.getChoices().get(0).getMessage().getContent());
      System.out.println("request_id: " + resp.getRequestId());
    }
  }
}
