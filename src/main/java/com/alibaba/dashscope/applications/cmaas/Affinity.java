/*
 * Copyright (c) 2026 Alibaba Group and its affiliates
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.alibaba.dashscope.applications.cmaas;

import com.alibaba.dashscope.applications.cmaas.model.Message;
import com.alibaba.dashscope.applications.cmaas.model.MessageContentBase;
import com.alibaba.dashscope.applications.cmaas.model.MessageContentText;
import com.alibaba.dashscope.applications.cmaas.model.ToolCallFunction;
import com.alibaba.dashscope.applications.cmaas.model.ToolFunction;
import com.alibaba.dashscope.applications.cmaas.utils.CryptoUtils;
import com.alibaba.dashscope.applications.cmaas.utils.HeaderUtils;
import com.alibaba.dashscope.applications.cmaas.utils.Json;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import okhttp3.Headers;

/** Session affinity resolution (port of {@code sdk/affinity.go}). */
final class Affinity {

  /** Request headers consulted for session affinity, in priority order. */
  public static final List<String> AFFINITY_HEADERS =
      Arrays.asList(
          "X-DashScope-CMaaS-Proxy-Affinity",
          "X-Claude-Code-Session-Id",
          "x-opencode-session",
          "x-session-affinity",
          "x-deepseek-harness-session-id");

  public static final int DEFAULT_AFFINITY_LONG_REQUEST_TOKENS = 8192;
  public static final int DEFAULT_AFFINITY_HASH_WINDOW_TOKENS = 8192;

  private static final String RANDOM_AFFINITY_PREFIX = "auto:rand:";
  private static final String SHORT_SHARD_AFFINITY_PREFIX = "auto:shard:";

  private static final SecureRandom RANDOM = new SecureRandom();

  private Affinity() {}

  static boolean isRandomAffinity(String affinity, Headers headers) {
    if (affinity == null || !affinity.startsWith(RANDOM_AFFINITY_PREFIX)) {
      return false;
    }
    for (String name : AFFINITY_HEADERS) {
      String value = HeaderUtils.firstValue(headers, name);
      if (value != null && !value.isEmpty()) {
        return false;
      }
    }
    return true;
  }

  static String randomShortShardAffinity(int shards) {
    long value = Integer.toUnsignedLong(RANDOM.nextInt());
    return SHORT_SHARD_AFFINITY_PREFIX + (value % shards);
  }

  /**
   * Selects an affinity key from session headers or request content.
   *
   * @param headers request headers (may be null)
   * @param messages request messages
   * @param tools request tools
   * @param longRequestTokens estimated-token threshold for content-based affinity
   * @param windowTokens estimated-token budget shared by tools and leading messages
   */
  public static String resolveAffinity(
      Headers headers,
      List<Message> messages,
      List<ToolFunction> tools,
      int longRequestTokens,
      int windowTokens) {
    for (String name : AFFINITY_HEADERS) {
      String value = HeaderUtils.firstValue(headers, name);
      if (value != null && !value.isEmpty()) {
        return value;
      }
    }

    if (messages == null || messages.isEmpty()) {
      return "auto:empty";
    }

    if (longRequestTokens <= 0) {
      longRequestTokens = DEFAULT_AFFINITY_LONG_REQUEST_TOKENS;
    }

    TokenThreshold threshold = tokensExceedThreshold(messages, tools, longRequestTokens);
    if (!threshold.exceeded) {
      return RANDOM_AFFINITY_PREFIX;
    }

    List<Message> windowMessages =
        leadingWindowMessages(messages, tools, threshold.toolsJson, windowTokens);
    AffinityPayload payload = new AffinityPayload();
    payload.messages = windowMessages;
    payload.tools = (tools == null || tools.isEmpty()) ? null : tools;
    byte[] raw;
    try {
      // Go's json.Marshal emits map keys sorted, so equivalent tool schemas always hash the same
      // there; Gson keeps the request-side insertion order of object-valued fields (e.g. a
      // FunctionDefinition's parameters). Canonicalize the tree — recursively sort object keys,
      // keep
      // array order — so semantically equal requests cannot land in different sessions just
      // because the client permuted JSON keys.
      raw = Json.toJsonBytes(canonicalizeForHash(Json.gson().toJsonTree(payload)));
    } catch (RuntimeException e) {
      return RANDOM_AFFINITY_PREFIX;
    }
    String hex = CryptoUtils.toHex(CryptoUtils.sha256(raw));
    return "auto:hash:" + hex.substring(0, 16);
  }

  /** Recursively sorts object keys (arrays keep their element order) for a stable hash input. */
  private static JsonElement canonicalizeForHash(JsonElement element) {
    if (element.isJsonArray()) {
      JsonArray out = new JsonArray();
      for (JsonElement child : element.getAsJsonArray()) {
        out.add(canonicalizeForHash(child));
      }
      return out;
    }
    if (!element.isJsonObject()) {
      return element;
    }
    JsonObject source = element.getAsJsonObject();
    List<String> names = new ArrayList<>(source.keySet());
    Collections.sort(names);
    JsonObject out = new JsonObject();
    for (String name : names) {
      out.add(name, canonicalizeForHash(source.get(name)));
    }
    return out;
  }

  private static final class AffinityPayload {
    public List<Message> messages;
    public List<ToolFunction> tools;
  }

  /** Go skips tools silently when json.Marshal fails; mirror that resilience. */
  private static byte[] marshalToolsOrNull(List<ToolFunction> tools) {
    try {
      return Json.toJsonBytes(tools);
    } catch (RuntimeException e) {
      return null;
    }
  }

  private static final class TokenThreshold {
    final boolean exceeded;
    final byte[] toolsJson;

    TokenThreshold(boolean exceeded, byte[] toolsJson) {
      this.exceeded = exceeded;
      this.toolsJson = toolsJson;
    }
  }

  private static TokenThreshold tokensExceedThreshold(
      List<Message> messages, List<ToolFunction> tools, int threshold) {
    TokenCounter counter = new TokenCounter(threshold);
    for (Message message : messages) {
      if (counter.add(message.getRole()) || counter.add(message.getContent())) {
        return new TokenThreshold(true, null);
      }
      if (message.getContents() != null) {
        for (MessageContentBase part : message.getContents()) {
          if (part instanceof MessageContentText
              && counter.add(((MessageContentText) part).getText())) {
            return new TokenThreshold(true, null);
          }
        }
      }
      if (counter.add(message.getReasoningContent())) {
        return new TokenThreshold(true, null);
      }
      if (message.getToolCalls() != null) {
        for (ToolCallFunction call : message.getToolCalls()) {
          ToolCallFunction toolCall = call;
          if (toolCall.getFunction() != null
              && (counter.add(toolCall.getFunction().getName())
                  || counter.add(toolCall.getFunction().getArguments()))) {
            return new TokenThreshold(true, null);
          }
        }
      }
    }
    if (tools != null && !tools.isEmpty()) {
      byte[] raw = marshalToolsOrNull(tools);
      if (raw != null) {
        return new TokenThreshold(counter.addBytes(raw), raw);
      }
    }
    return new TokenThreshold(false, null);
  }

  private static List<Message> leadingWindowMessages(
      List<Message> messages, List<ToolFunction> tools, byte[] toolsJson, int windowTokens) {
    if (windowTokens <= 0) {
      windowTokens = DEFAULT_AFFINITY_HASH_WINDOW_TOKENS;
    }
    TokenCounter counter = new TokenCounter(windowTokens);
    int count = 0;
    boolean anchored = false;
    byte[] effectiveToolsJson = toolsJson;
    for (Message message : messages) {
      count++;
      counter.add(message.getRole());
      counter.add(message.getContent());
      if (message.getContents() != null) {
        for (MessageContentBase part : message.getContents()) {
          if (part instanceof MessageContentText) {
            counter.add(((MessageContentText) part).getText());
          }
        }
      }
      counter.add(message.getReasoningContent());
      if (message.getToolCalls() != null) {
        for (ToolCallFunction call : message.getToolCalls()) {
          ToolCallFunction toolCall = call;
          if (toolCall.getFunction() != null
              && (counter.add(toolCall.getFunction().getName())
                  || counter.add(toolCall.getFunction().getArguments()))) {
            break;
          }
        }
      }
      if (!anchored && !"system".equals(message.getRole())) {
        anchored = true;
        if (!counter.crossed && effectiveToolsJson == null && tools != null && !tools.isEmpty()) {
          effectiveToolsJson = marshalToolsOrNull(tools);
        }
        counter.addBytes(effectiveToolsJson);
      }
      if (anchored && counter.crossed) {
        break;
      }
    }
    return messages.subList(0, count);
  }

  /** Estimates the prompt token count (retained for calibration). */
  public static int estimateTokens(List<Message> messages, List<ToolFunction> tools) {
    TokenCounter counter = new TokenCounter(0);
    for (Message message : messages) {
      counter.add(message.getRole());
      counter.add(message.getContent());
      if (message.getContents() != null) {
        for (MessageContentBase part : message.getContents()) {
          if (part instanceof MessageContentText) {
            counter.add(((MessageContentText) part).getText());
          }
        }
      }
      counter.add(message.getReasoningContent());
      if (message.getToolCalls() != null) {
        for (ToolCallFunction call : message.getToolCalls()) {
          ToolCallFunction toolCall = call;
          if (toolCall.getFunction() != null) {
            counter.add(toolCall.getFunction().getName());
            counter.add(toolCall.getFunction().getArguments());
          }
        }
      }
    }
    if (tools != null && !tools.isEmpty()) {
      counter.add(new String(Json.toJsonBytes(tools), StandardCharsets.UTF_8));
    }
    return counter.tokens();
  }

  /**
   * Estimates each Han rune as 3/5 of a token and every other byte as 1/4 of a token. Counting
   * stops at threshold when it is positive.
   */
  private static final class TokenCounter {
    private int hanRunes;
    private int otherBytes;
    private final int threshold;
    private boolean crossed;

    TokenCounter(int threshold) {
      this.threshold = threshold;
    }

    boolean add(String value) {
      if (crossed || value == null) {
        return crossed;
      }
      // Check the threshold after every code point and bail out mid-string once crossed,
      // matching Go's tokenCounter.add — long prompts must not be scanned to the end.
      for (int offset = 0; offset < value.length(); ) {
        int codePoint = value.codePointAt(offset);
        if (Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.HAN) {
          hanRunes++;
        } else {
          otherBytes += utf8Length(codePoint);
        }
        offset += Character.charCount(codePoint);
        if (threshold > 0 && tokens() >= threshold) {
          crossed = true;
          return true;
        }
      }
      return crossed;
    }

    boolean addBytes(byte[] data) {
      if (crossed || data == null) {
        return crossed;
      }
      return add(new String(data, StandardCharsets.UTF_8));
    }

    int tokens() {
      return hanRunes * 3 / 5 + otherBytes / 4;
    }

    private static int utf8Length(int codePoint) {
      if (codePoint < 0x80) {
        return 1;
      } else if (codePoint < 0x800) {
        return 2;
      } else if (codePoint < 0x10000) {
        return 3;
      }
      return 4;
    }
  }
}
