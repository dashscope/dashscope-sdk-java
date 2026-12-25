// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.chat;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.examples.ExampleSupport;
import com.alibaba.dashscope.types.completions.ChatCompletion;
import com.alibaba.dashscope.types.completions.ChatCompletionCreateParams;
import com.alibaba.dashscope.types.messages.Message;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * Structured output via {@code response_format}: {@code json_object} (any JSON object) and {@code
 * json_schema} (JSON conforming to a supplied JSON Schema). The parameter is a plain map passed
 * through to the server as {@code response_format}; whether the schema is enforced depends on model
 * support. {@code json_schema} needs a supported model (e.g. qwen4-max); unsupported models
 * silently behave like {@code json_object}.
 */
public final class ChatCompletionsResponseFormat {

  public static void main(String[] args) throws Exception {
    String model = System.getenv().getOrDefault("DASHSCOPE_MODEL", "qwen4-max");

    try (DashScopeClient client = ExampleSupport.client()) {
      // json_object: the model replies with a JSON object; the prompt should mention JSON.
      System.out.println("----- response_format=json_object -----");
      Map<String, Object> jsonObject = new HashMap<>();
      jsonObject.put("type", "json_object");
      ChatCompletion objectResp =
          client
              .chat()
              .completions()
              .create(
                  ChatCompletionCreateParams.builder()
                      .model(model)
                      .messages(
                          Arrays.asList(
                              Message.system("You are a helpful assistant."),
                              Message.user("请将 userId=123, userName=test 按照 json 格式输出")))
                      .responseFormat(jsonObject)
                      .build());
      System.out.println(objectResp.outputText());

      // json_schema: the reply must conform to the schema below (strict structured output).
      System.out.println("----- response_format=json_schema -----");
      Map<String, Object> answer = new HashMap<>();
      answer.put("type", "number");
      Map<String, Object> properties = new HashMap<>();
      properties.put("answer", answer);
      Map<String, Object> schema = new HashMap<>();
      schema.put("type", "object");
      schema.put("properties", properties);
      schema.put("required", Collections.singletonList("answer"));
      schema.put("additionalProperties", false);
      Map<String, Object> jsonSchema = new HashMap<>();
      jsonSchema.put("name", "math_answer");
      jsonSchema.put("strict", true);
      jsonSchema.put("schema", schema);
      Map<String, Object> schemaFormat = new HashMap<>();
      schemaFormat.put("type", "json_schema");
      schemaFormat.put("json_schema", jsonSchema);
      ChatCompletion schemaResp =
          client
              .chat()
              .completions()
              .create(
                  ChatCompletionCreateParams.builder()
                      .model(model)
                      .messages(
                          Arrays.asList(
                              Message.system("You are a helpful assistant."),
                              Message.user("计算 123 + 456，把结果填入 answer 字段")))
                      .responseFormat(schemaFormat)
                      .build());
      System.out.println(schemaResp.outputText());
    }
  }
}
