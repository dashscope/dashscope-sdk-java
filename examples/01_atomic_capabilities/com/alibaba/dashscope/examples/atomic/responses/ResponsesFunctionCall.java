// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.responses;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.examples.ExampleSupport;
import com.alibaba.dashscope.types.responses.FunctionTool;
import com.alibaba.dashscope.types.responses.ResponseCreateParams;
import com.alibaba.dashscope.types.responses.ResponseOutputItem;
import com.alibaba.dashscope.types.responses.StoredResponse;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Function-call round trip: echo the function_call item, then send function_call_output. */
public final class ResponsesFunctionCall {
  public static void main(String[] args) {
    Map<String, Object> schema = new LinkedHashMap<>();
    schema.put("type", "object");
    Map<String, Object> city = new LinkedHashMap<>();
    city.put("type", "string");
    schema.put("properties", Collections.singletonMap("city", city));
    schema.put("required", Collections.singletonList("city"));
    FunctionTool tool =
        FunctionTool.builder()
            .name("get_weather")
            .description("Get the weather for a city")
            .parameters(schema)
            .build();
    try (DashScopeClient client = ExampleSupport.client()) {
      StoredResponse call =
          client
              .responses()
              .create(
                  ResponseCreateParams.builder()
                      .model("qwen-plus")
                      .input("What is the weather in Hangzhou?")
                      .tools(Collections.singletonList(tool))
                      .build());
      for (ResponseOutputItem item : call.getOutput()) {
        if (!"function_call".equals(item.getType())) {
          continue;
        }
        System.out.println("call: " + item.getName() + " " + item.getArguments());
        Map<String, Object> callItem = new LinkedHashMap<>();
        callItem.put("type", "function_call");
        callItem.put("call_id", item.getCallId());
        callItem.put("name", item.getName());
        callItem.put("arguments", item.getArguments());
        Map<String, Object> outputItem = new LinkedHashMap<>();
        outputItem.put("type", "function_call_output");
        outputItem.put("call_id", item.getCallId());
        outputItem.put("output", "Sunny, 25C");
        // function_call_output 必须紧跟同 call_id 的 function_call（SDK 本地校验）。
        StoredResponse answer =
            client
                .responses()
                .create(
                    ResponseCreateParams.builder()
                        .model("qwen-plus")
                        .input(Arrays.asList(callItem, outputItem))
                        .previousResponseId(call.getId())
                        .build());
        System.out.println("answer: " + answer.outputText());
      }
    }
  }
}
