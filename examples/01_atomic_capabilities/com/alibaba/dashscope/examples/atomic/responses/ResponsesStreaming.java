// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.responses;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.examples.ExampleSupport;
import com.alibaba.dashscope.resources.responses.ResponsesStream;
import com.alibaba.dashscope.types.responses.ResponseCreateParams;
import com.alibaba.dashscope.types.responses.StoredResponse;

/** SSE streaming: text deltas, then the terminal full response (two single-use streams). */
public final class ResponsesStreaming {
  public static void main(String[] args) {
    ResponseCreateParams params =
        ResponseCreateParams.builder().model("qwen-plus").input("Say hello.").build();
    try (DashScopeClient client = ExampleSupport.client()) {
      try (ResponsesStream stream = client.responses().createStreaming(params)) {
        for (String delta : stream.textStream()) {
          System.out.print(delta);
        }
        System.out.println();
      }
      try (ResponsesStream stream = client.responses().createStreaming(params)) {
        StoredResponse finalResponse = stream.getFinalResponse();
        System.out.println(
            "final: " + finalResponse.outputText() + " status=" + finalResponse.getStatus());
      }
    }
  }
}
