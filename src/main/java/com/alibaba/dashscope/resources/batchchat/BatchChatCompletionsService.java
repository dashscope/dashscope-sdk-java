// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.batchchat;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.config.ResolvedConfig;
import com.alibaba.dashscope.shared.CompatibleChatRequest;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import com.alibaba.dashscope.types.completions.ChatCompletion;
import com.alibaba.dashscope.types.completions.ChatCompletionCreateParams;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Duration;

/**
 * Batch chat completions (spec §2.2/§7): OpenAI-shaped flat body on the dedicated batch gateway.
 * SDK-derived roots pin the documented batch host — no region/workspace derivation; an explicit
 * base URL is preserved as the service root (escape hatch). Single request, never streaming;
 * default timeout 3600s, custom values bounded to 60..3600s.
 */
public final class BatchChatCompletionsService {
  static final String MODULE = "batch_chat";
  static final String BATCH_GATEWAY =
      "https://batch.dashscope.aliyuncs.com/compatible-mode/v1/chat/completions";
  private static final String COMPLETIONS_PATH = "/chat/completions";
  private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(3600);
  private static final Duration MIN_TIMEOUT = Duration.ofSeconds(60);

  private final HttpTransport transport;

  public BatchChatCompletionsService(HttpTransport transport) {
    this.transport = transport;
  }

  static String endpoint(ResolvedConfig config) {
    String base = config.getBaseUrl();
    if (!config.isBaseUrlConfigured()) {
      return BATCH_GATEWAY;
    }
    return base.endsWith(COMPLETIONS_PATH) ? base : base + COMPLETIONS_PATH;
  }

  /** null → 3600s; custom values must land in 60..3600s inclusive (server holds ≤3600s). */
  static Duration effectiveTimeout(Duration custom) {
    if (custom == null) {
      return DEFAULT_TIMEOUT;
    }
    if (custom.compareTo(MIN_TIMEOUT) < 0 || custom.compareTo(DEFAULT_TIMEOUT) > 0) {
      throw new IllegalArgumentException(
          "batch chat timeout must be in 60..3600 seconds: " + custom);
    }
    return custom;
  }

  public ChatCompletion create(ChatCompletionCreateParams params) {
    return create(params, RequestOptions.NONE);
  }

  public ChatCompletion create(ChatCompletionCreateParams params, RequestOptions options) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    RequestOptions.Builder builder = opts.toBuilder().timeout(effectiveTimeout(opts.getTimeout()));
    // Queued inference has no idempotency key: default zero retries (spec §5.1).
    if (opts.getMaxRetries() == null) {
      builder.maxRetries(0);
    }
    ResponseEnvelope envelope =
        transport.execute(endpoint(transport.config()), buildBody(params), MODULE, builder.build());
    ChatCompletion result =
        JsonSupport.mapper()
            .convertValue(
                envelope.getBody() == null ? JsonSupport.missingNode() : envelope.getBody(),
                ChatCompletion.class);
    result.fillEnvelope(
        JsonSupport.requestId(envelope.getBody(), envelope.getHeaders()),
        envelope.getStatusCode(),
        JsonSupport.errorCode(envelope.getBody()),
        JsonSupport.errorMessage(envelope.getBody()),
        envelope.getHeaders());
    return result;
  }

  /** OpenAI flat body (spec §7); stream settings are ignored — batch chat is never streaming. */
  static ObjectNode buildBody(ChatCompletionCreateParams params) {
    String model = params.getModel();
    if (model == null || model.trim().isEmpty()) {
      throw new IllegalArgumentException("model must be a non-empty string");
    }
    ObjectMapper mapper = JsonSupport.mapper();
    ObjectNode root = mapper.createObjectNode();
    root.put("model", model);
    root.set("messages", CompatibleChatRequest.buildMessages(mapper, params.getMessages(), true));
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
    root.remove("stream");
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
