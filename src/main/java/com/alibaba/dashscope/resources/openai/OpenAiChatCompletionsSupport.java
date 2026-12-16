// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.openai;

import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.completions.ChatCompletionCreateParams;
import com.alibaba.dashscope.types.messages.Message;
import com.alibaba.dashscope.types.multimodal.ContentPart;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Map;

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
    root.set("messages", buildMessages(mapper, params.getMessages()));
    putIfNotNull(root, "temperature", params.getTemperature());
    putIfNotNull(root, "top_p", params.getTopP());
    putIfNotNull(root, "max_tokens", params.getMaxTokens());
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
    if (stream) {
      root.put("stream", true);
    } else {
      root.remove("stream");
    }
    return root;
  }

  private static ArrayNode buildMessages(ObjectMapper mapper, List<Message> messages) {
    ArrayNode result = mapper.createArrayNode();
    for (Message message : messages) {
      ObjectNode item = mapper.valueToTree(message);
      if (message.getContentParts() != null) {
        ArrayNode content = item.putArray("content");
        for (ContentPart part : message.getContentParts()) {
          content.add(buildContentPart(mapper, part));
        }
      }
      result.add(item);
    }
    return result;
  }

  private static ObjectNode buildContentPart(ObjectMapper mapper, ContentPart part) {
    Map<String, Object> entries = part.asMap();
    ObjectNode out = mapper.createObjectNode();
    if (entries.containsKey("text")) {
      out.put("type", "text");
      out.set("text", mapper.valueToTree(entries.get("text")));
      copyIfPresent(out, mapper, entries, "cache_control");
      return out;
    }
    if (entries.containsKey("image")) {
      if (entries.get("enable_rotate") != null) {
        throw new IllegalArgumentException("image enable_rotate requires the native protocol");
      }
      out.put("type", "image_url");
      ObjectNode imageUrl = out.putObject("image_url");
      imageUrl.set("url", mapper.valueToTree(entries.get("image")));
      if (entries.get("detail") != null) {
        imageUrl.set("detail", mapper.valueToTree(entries.get("detail")));
      }
      copyIfPresent(out, mapper, entries, "min_pixels", "max_pixels", "cache_control");
      return out;
    }
    if (entries.containsKey("audio")) {
      if (entries.get("audio") == null) {
        throw new IllegalArgumentException("audio part requires a URL or inline data");
      }
      out.put("type", "input_audio");
      ObjectNode inputAudio = out.putObject("input_audio");
      inputAudio.set("data", mapper.valueToTree(entries.get("audio")));
      copyIfPresent(inputAudio, mapper, entries, "format");
      copyIfPresent(out, mapper, entries, "cache_control");
      return out;
    }
    if (entries.containsKey("video")) {
      Object video = entries.get("video");
      if (video instanceof List<?>) {
        out.put("type", "video");
        out.set("video", mapper.valueToTree(video));
      } else if (video != null) {
        out.put("type", "video_url");
        out.putObject("video_url").set("url", mapper.valueToTree(video));
      } else {
        throw new IllegalArgumentException("video part requires a URL or frame list");
      }
      copyIfPresent(
          out, mapper, entries, "fps", "min_pixels", "max_pixels", "total_pixels", "cache_control");
      return out;
    }
    throw new IllegalArgumentException(
        "unsupported content part; expected text, image, audio, or video");
  }

  private static void copyIfPresent(
      ObjectNode out, ObjectMapper mapper, Map<String, Object> entries, String... keys) {
    for (String key : keys) {
      if (entries.get(key) != null) {
        out.set(key, mapper.valueToTree(entries.get(key)));
      }
    }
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
