// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.shared;

import com.alibaba.dashscope.types.completions.ChatCompletionCreateParams;
import com.alibaba.dashscope.types.messages.Message;
import com.alibaba.dashscope.types.multimodal.ContentPart;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Map;

/** Internal wire mapping shared by OpenAI-compatible Chat and Batch Chat. */
public final class CompatibleChatRequest {
  private CompatibleChatRequest() {}

  public static void putTokenLimit(ObjectNode body, ChatCompletionCreateParams params) {
    if (params.getMaxCompletionTokens() != null) {
      body.put("max_completion_tokens", params.getMaxCompletionTokens());
    } else if (params.getMaxTokens() != null) {
      body.put("max_tokens", params.getMaxTokens());
    }
  }

  /**
   * Normalizes the token limit after merging passthrough keys. A non-null modern limit wins over
   * the legacy cap; an explicit JSON-null modern limit means "unset" (Jackson {@code has()} is true
   * for explicit nulls), so the null key is dropped and the real legacy cap survives.
   */
  public static void preferCompletionTokenLimit(ObjectNode body) {
    JsonNode modern = body.get("max_completion_tokens");
    if (modern == null) {
      return;
    }
    if (modern.isNull()) {
      body.remove("max_completion_tokens");
      return;
    }
    body.remove("max_tokens");
  }

  /** Batch Chat preserves explicitly wire-shaped parts that it previously passed through. */
  public static ArrayNode buildMessages(
      ObjectMapper mapper, List<Message> messages, boolean preserveWireParts) {
    ArrayNode result = mapper.createArrayNode();
    for (Message message : messages) {
      ObjectNode item = mapper.valueToTree(message);
      if (message.getContentParts() != null) {
        ArrayNode content = item.putArray("content");
        for (ContentPart part : message.getContentParts()) {
          content.add(buildContentPart(mapper, part, preserveWireParts));
        }
      }
      result.add(item);
    }
    return result;
  }

  private static ObjectNode buildContentPart(
      ObjectMapper mapper, ContentPart part, boolean preserveWireParts) {
    Map<String, Object> entries = part.asMap();
    if (preserveWireParts && entries.get("type") instanceof String) {
      return mapper.valueToTree(entries);
    }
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
}
