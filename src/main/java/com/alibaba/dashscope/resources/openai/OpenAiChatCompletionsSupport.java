// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.openai;

import com.alibaba.dashscope.shared.CompatibleChatRequest;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.completions.ChatCompletionCreateParams;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Wire mapping for the OpenAI-compatible chat protocol: flat top-level body (no input/parameters
 * envelope). The stream flag is method-owned: create strips any passthrough-injected stream key,
 * createStreaming forces stream=true. Native-only keys (result_format, incremental_output) are
 * never emitted.
 */
final class OpenAiChatCompletionsSupport {
  private OpenAiChatCompletionsSupport() {}

  static final String PATH = "/chat/completions";

  /** Functional-area tag for x-dashscope-sdk-client. */
  static final String MODULE = "openai";

  static ObjectNode buildBody(ChatCompletionCreateParams params, boolean stream) {
    String model = params.getModel();
    if (model == null || model.trim().isEmpty()) {
      throw new IllegalArgumentException("model must be a non-empty string");
    }
    ObjectMapper mapper = JsonSupport.mapper();
    ObjectNode root = mapper.createObjectNode();
    root.put("model", model);
    root.set("messages", CompatibleChatRequest.buildMessages(mapper, params.getMessages(), false));
    putIfNotNull(root, "temperature", params.getTemperature());
    putIfNotNull(root, "top_p", params.getTopP());
    CompatibleChatRequest.putTokenLimit(root, params);
    putIfNotNull(root, "seed", params.getSeed());
    putIfNotNull(root, "presence_penalty", params.getPresencePenalty());
    putIfNotNull(root, "repetition_penalty", params.getRepetitionPenalty());
    putIfNotNull(root, "enable_thinking", params.getEnableThinking());
    putIfNotNull(root, "top_k", params.getTopK());
    putIfNotNull(root, "thinking_budget", params.getThinkingBudget());
    putIfNotNull(root, "enable_search", params.getEnableSearch());
    putIfNotNull(root, "n", params.getN());
    putIfNotNull(root, "logprobs", params.getLogprobs());
    putIfNotNull(root, "top_logprobs", params.getTopLogprobs());
    putIfNotNull(root, "parallel_tool_calls", params.getParallelToolCalls());
    if (params.getStop() != null) {
      ArrayNode stop = root.putArray("stop");
      params.getStop().forEach(stop::add);
    }
    if (params.getResponseFormat() != null) {
      root.set("response_format", mapper.valueToTree(params.getResponseFormat()));
    }
    if (params.getSearchOptions() != null) {
      root.set("search_options", mapper.valueToTree(params.getSearchOptions()));
    }
    if (params.getToolChoice() != null) {
      root.set("tool_choice", mapper.valueToTree(params.getToolChoice()));
    }
    if (params.getTools() != null) {
      root.set("tools", mapper.valueToTree(params.getTools()));
    }
    if (params.getExtraInput() != null) {
      params.getExtraInput().forEach((k, v) -> root.set(k, mapper.valueToTree(v)));
    }
    if (params.getParameters() != null) {
      params.getParameters().forEach((k, v) -> root.set(k, mapper.valueToTree(v)));
    }
    CompatibleChatRequest.preferCompletionTokenLimit(root);
    if (stream) {
      root.put("stream", true);
    } else {
      root.remove("stream");
    }
    return root;
  }

  private static void putIfNotNull(ObjectNode node, String key, Double value) {
    if (value != null) {
      node.put(key, value);
    }
  }

  private static void putIfNotNull(ObjectNode node, String key, Integer value) {
    if (value != null) {
      node.put(key, value);
    }
  }

  private static void putIfNotNull(ObjectNode node, String key, Boolean value) {
    if (value != null) {
      node.put(key, value);
    }
  }
}
