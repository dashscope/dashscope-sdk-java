// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.recipes.responses;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.examples.ExampleSupport;
import com.alibaba.dashscope.types.responses.FunctionTool;
import com.alibaba.dashscope.types.responses.ResponseCreateParams;
import com.alibaba.dashscope.types.responses.ResponseOutputItem;
import com.alibaba.dashscope.types.responses.StoredResponse;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** A bounded Responses function loop with a read-only, synthetic order lookup. */
public final class ResponsesToolLoop {
  private static final ObjectMapper JSON =
      new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
  private static final String TOOL = "get_order_status";
  private static final int MAX_TOOL_ROUNDS = 3;

  private ResponsesToolLoop() {}

  public static void main(String[] args) {
    if (args.length == 0) {
      System.out.println(run(ResponsesToolLoop::scriptedResponse));
    } else if (args.length == 1 && "--live".equals(args[0])) {
      // Avoid replaying a POST with unknown outcome. The local tool has no side effects.
      RequestOptions options =
          RequestOptions.builder().timeout(Duration.ofSeconds(20)).maxRetries(0).build();
      try (DashScopeClient client = ExampleSupport.client()) {
        System.out.println(run(params -> client.responses().create(params, options)));
      }
    } else {
      throw new IllegalArgumentException("Usage: ResponsesToolLoop [--live]");
    }
  }

  private static String run(Function<ResponseCreateParams, StoredResponse> create) {
    Object input = "Has demo order ORD-1042 shipped? Use the order lookup tool.";
    String previous = null;
    Set<String> answeredCalls = new HashSet<>();
    Map<String, Object> schema = new LinkedHashMap<>();
    schema.put("type", "object");
    schema.put("properties", Collections.singletonMap("order_id", fields("type", "string")));
    schema.put("required", Collections.singletonList("order_id"));
    schema.put("additionalProperties", false);
    FunctionTool tool =
        FunctionTool.builder()
            .name(TOOL)
            .description("Look up a demo order")
            .parameters(schema)
            .build();

    for (int round = 0; round <= MAX_TOOL_ROUNDS; round++) {
      StoredResponse response =
          create.apply(
              ResponseCreateParams.builder()
                  .model("qwen-plus")
                  .instructions("Only report order status from the tool. Never invent a status.")
                  .input(input)
                  .previousResponseId(previous)
                  .store(true) // previous_response_id relies on server-side storage.
                  .tools(Collections.singletonList(tool))
                  .maxOutputTokens(512)
                  .build());
      if (response.isError() || !"completed".equals(response.getStatus())) {
        throw new IllegalStateException("Response did not complete: " + response.getStatus());
      }
      List<Map<String, Object>> next = new ArrayList<>();
      for (ResponseOutputItem call : response.getOutput()) {
        if (!"function_call".equals(call.getType())) {
          continue;
        }
        if (round == MAX_TOOL_ROUNDS) {
          throw new IllegalStateException("Tool round limit reached before a final answer");
        }
        String id = call.getCallId();
        if (id == null || id.trim().isEmpty() || !answeredCalls.add(id)) {
          throw new IllegalStateException("Missing or repeated tool call ID");
        }
        // Each output immediately follows its matching call in the Responses input array.
        next.add(functionCall(id, call.getName(), call.getArguments()));
        next.add(fields("type", "function_call_output", "call_id", id, "output", lookup(call)));
      }
      if (next.isEmpty()) {
        String answer = response.outputText();
        if (answer.trim().isEmpty()) {
          throw new IllegalStateException("Completed response had no answer");
        }
        return answer;
      }
      previous = response.getId();
      if (previous == null || previous.trim().isEmpty()) {
        throw new IllegalStateException("Missing response ID for the next turn");
      }
      input = next;
    }
    throw new IllegalStateException("Missing final response");
  }

  private static String lookup(ResponseOutputItem call) {
    if (!TOOL.equals(call.getName())) {
      return "{\"error\":\"unknown_tool\"}";
    }
    String arguments = call.getArguments();
    if (arguments == null || arguments.length() > 256) {
      return "{\"error\":\"invalid_arguments\"}";
    }
    try {
      JsonNode args = JSON.readTree(arguments);
      if (args == null || !args.isObject() || args.size() != 1) {
        return "{\"error\":\"invalid_arguments\"}";
      }
      JsonNode id = args.path("order_id");
      if (!id.isTextual() || !id.asText().matches("ORD-[0-9]{4}")) {
        return "{\"error\":\"invalid_arguments\"}";
      }
      return "ORD-1042".equals(id.asText())
          ? "{\"status\":\"shipped\"}"
          : "{\"error\":\"order_not_found\"}";
    } catch (JsonProcessingException e) {
      return "{\"error\":\"invalid_arguments\"}";
    }
  }

  private static StoredResponse scriptedResponse(ResponseCreateParams request) {
    if (request.getPreviousResponseId() == null) {
      return response(
          "resp-demo-1",
          Arrays.asList(
              functionCall("call-demo-1", TOOL, "{\"order_id\":\"ORD-1042\"}"),
              functionCall("call-demo-2", TOOL, "{\"order_id\":1042}")));
    }
    JsonNode input = JSON.valueToTree(request.getInput());
    if (!"resp-demo-1".equals(request.getPreviousResponseId()) || input.size() != 4) {
      throw new IllegalStateException("Unexpected tool round trip");
    }
    checkPair(input, 0, "call-demo-1", "{\"status\":\"shipped\"}");
    checkPair(input, 2, "call-demo-2", "{\"error\":\"invalid_arguments\"}");
    Map<String, Object> answer = fields("type", "output_text", "text", "ORD-1042 has shipped.");
    Map<String, Object> message =
        fields(
            "type", "message", "role", "assistant", "content", Collections.singletonList(answer));
    return response("resp-demo-2", Collections.singletonList(message));
  }

  private static void checkPair(JsonNode input, int index, String id, String result) {
    JsonNode call = input.path(index);
    JsonNode output = input.path(index + 1);
    if (!"function_call".equals(call.path("type").asText())
        || !"function_call_output".equals(output.path("type").asText())
        || !id.equals(call.path("call_id").asText())
        || !id.equals(output.path("call_id").asText())
        || !result.equals(output.path("output").asText())) {
      throw new IllegalStateException("Unexpected result for " + id);
    }
  }

  private static StoredResponse response(String id, List<Map<String, Object>> items) {
    return JSON.convertValue(
        fields("id", id, "status", "completed", "output", items), StoredResponse.class);
  }

  private static Map<String, Object> functionCall(String id, String name, String arguments) {
    return fields("type", "function_call", "call_id", id, "name", name, "arguments", arguments);
  }

  private static Map<String, Object> fields(Object... pairs) {
    Map<String, Object> map = new LinkedHashMap<>();
    for (int i = 0; i < pairs.length; i += 2) {
      map.put((String) pairs[i], pairs[i + 1]);
    }
    return map;
  }
}
