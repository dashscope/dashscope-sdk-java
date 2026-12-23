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

import com.alibaba.dashscope.applications.cmaas.utils.HeaderUtils;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import io.reactivex.Flowable;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * A multi-format raw-JSON client for CMaaS confidential inference, for building proxies and
 * gateways.
 *
 * <p>Each wire format is a thin translation layer over the shared engine (session negotiation, ECDH
 * key agreement, AES-GCM content encryption/decryption, attestation and transparency-log
 * verification, session recovery). New formats are added as method pairs here, never as new
 * clients:
 *
 * <ul>
 *   <li>{@link #openAiChatCompletion(String)} / {@link #openAiChatCompletionStream(String)} —
 *       OpenAI Chat Completions.
 *   <li>OpenAI Responses and Anthropic Messages — planned, same pattern.
 *   <li>{@link #dashScope(String)} / {@link #dashScopeStream(String)} — the native DashScope
 *       gateway envelope, passed through verbatim.
 * </ul>
 *
 * <p>For OpenAI Chat Completions, the caller supplies a plaintext OpenAI request (top-level {@code
 * model} and {@code messages}, plus sampling parameters such as {@code temperature}, {@code
 * max_tokens}, {@code tools}, ...). Responses come back in the OpenAI shape: a {@code
 * chat.completion} object, or a stream of {@code chat.completion.chunk} objects completing normally
 * at stream end (no {@code [DONE]} sentinel — the Flowable itself signals completion). The gateway
 * usage fields ({@code input_tokens}/{@code output_tokens}) are renamed to the OpenAI {@code
 * prompt_tokens}/{@code completion_tokens}. The {@code stream} flag in the request JSON is ignored:
 * streaming is selected by the method, not the flag. Request conversion is allowlist-based: unknown
 * top-level OpenAI fields are dropped rather than forwarded in plaintext. Legacy {@code functions}
 * and {@code function_call} are normalized to encrypted {@code tools}/{@code tool_choice}.
 */
public final class CmaasProtocolProxy implements AutoCloseable {

  /** OpenAI parameters that are explicitly supported and safe to forward. Unknown fields drop. */
  private static final java.util.List<String> PASSTHROUGH_PARAMETERS =
      Arrays.asList(
          "temperature",
          "top_p",
          "top_k",
          "frequency_penalty",
          "presence_penalty",
          "repetition_penalty",
          "reasoning_effort",
          "logprobs",
          "top_logprobs",
          "n",
          "seed",
          "response_format",
          // chat_template_kwargs is deliberately absent: it is plaintext on the wire, so
          // normalizeChatTemplateKwargs is its only way into the envelope. Copying it here would
          // carry unknown (unencrypted) fields whenever the allowlist below yields nothing.
          "parallel_tool_calls");

  private final CmaasJsonClient delegate;

  /**
   * Creates a proxy sharing the given client's session engine. The proxy does not own the engine:
   * {@link #close()} is a no-op here — close the {@link Client} instead.
   */
  public CmaasProtocolProxy(Client client) {
    this.delegate = new CmaasJsonClient(client);
  }

  /** The underlying session engine (internal use). */
  SessionManager sessionManager() {
    return delegate.sessionManager();
  }

  @Override
  public void close() {
    // No-op: the proxy is a view over the client's engine; close the owning Client instead.
    delegate.close();
  }

  /**
   * Non-streaming inference in OpenAI Chat Completions format.
   *
   * @param openAiRequestJson plaintext OpenAI request, e.g. {@code {"model":"qwen-...",
   *     "messages":[{"role":"user","content":"hi"}], "max_tokens":128}}
   * @return decrypted OpenAI {@code chat.completion} JSON
   */
  public String openAiChatCompletion(String openAiRequestJson) {
    return openAiChatCompletion(openAiRequestJson, null);
  }

  /**
   * Same as {@link #openAiChatCompletion(String)}, with headers from the upstream request feeding
   * session affinity (e.g. {@code X-Claude-Code-Session-Id}), so a proxy can pin each of its
   * callers to a sticky backend session. Header names are matched case-insensitively; they steer
   * session selection only and are not forwarded on the wire.
   */
  public String openAiChatCompletion(String openAiRequestJson, Map<String, String> headers) {
    ParsedRequest request = parseRequest(openAiRequestJson, false);
    String gatewayResponse = delegate.chat(request.envelopeJson(), HeaderUtils.fromMap(headers));
    return toCompletion(gatewayResponse, request).toString();
  }

  /**
   * Streaming inference in OpenAI Chat Completions format. Emits each decrypted chunk as an OpenAI
   * {@code chat.completion.chunk} JSON string, followed by one usage-only chunk unless {@code
   * stream_options.include_usage} is false; completes when the stream ends. The SSE read loop is
   * blocking — reactive consumers should {@code subscribeOn(Schedulers.io())}.
   */
  public Flowable<String> openAiChatCompletionStream(String openAiRequestJson) {
    return openAiChatCompletionStream(openAiRequestJson, null);
  }

  /** Same as {@link #openAiChatCompletionStream(String)}, with affinity headers. */
  public Flowable<String> openAiChatCompletionStream(
      String openAiRequestJson, Map<String, String> headers) {
    ParsedRequest request = parseRequest(openAiRequestJson, true);
    return Flowable.defer(
        () -> {
          OpenAiStreamState state = new OpenAiStreamState(request);
          return delegate.stream(request.envelopeJson(), HeaderUtils.fromMap(headers))
              .map(frame -> state.chunk(frame))
              .filter(chunk -> chunk.getAsJsonArray("choices").size() > 0)
              .map(JsonObject::toString)
              .concatWith(
                  Flowable.defer(
                      () -> {
                        JsonObject usage = state.finishUsage();
                        return usage == null ? Flowable.empty() : Flowable.just(usage.toString());
                      }));
        });
  }

  /**
   * Non-streaming passthrough of a native DashScope gateway envelope ({@code {"model": ...,
   * "input": {"messages": [...]}, "parameters": {...}}}); returns the decrypted gateway response
   * JSON.
   */
  public String dashScope(String envelopeJson) {
    return dashScope(envelopeJson, null);
  }

  /** Same as {@link #dashScope(String)}, with affinity headers. */
  public String dashScope(String envelopeJson, Map<String, String> headers) {
    return delegate.chat(envelopeJson, HeaderUtils.fromMap(headers));
  }

  /**
   * Streaming passthrough of a native DashScope gateway envelope; emits each decrypted SSE chunk
   * frame as a JSON string and completes on {@code [DONE]}.
   */
  public Flowable<String> dashScopeStream(String envelopeJson) {
    return dashScopeStream(envelopeJson, null);
  }

  /** Same as {@link #dashScopeStream(String)}, with affinity headers. */
  public Flowable<String> dashScopeStream(String envelopeJson, Map<String, String> headers) {
    return delegate.stream(envelopeJson, HeaderUtils.fromMap(headers));
  }

  /**
   * Non-streaming inference in Anthropic Messages API format ({@code POST /v1/messages}).
   *
   * @param anthropicRequestJson plaintext Anthropic request, e.g. {@code {"model":"qwen-...",
   *     "max_tokens":128, "messages":[{"role":"user","content":"hi"}]}}
   * @return decrypted Anthropic {@code message} JSON ({@code type:"message"}, content blocks)
   * @throws ValidationException for requests failing local validation (map to a 400 via {@link
   *     #toAnthropicErrorJson})
   */
  public String anthropicMessages(String anthropicRequestJson) {
    return anthropicMessages(anthropicRequestJson, null);
  }

  /** Same as {@link #anthropicMessages(String)}, with affinity headers. */
  public String anthropicMessages(String anthropicRequestJson, Map<String, String> headers) {
    AnthropicMessages.Parsed request = AnthropicMessages.toEnvelope(anthropicRequestJson, false);
    String gatewayResponse =
        delegate.chat(request.envelope.toString(), HeaderUtils.fromMap(headers));
    return AnthropicMessages.toMessage(
            parseFrame(gatewayResponse, "gateway response"), request.model, request.toolChoiceNone)
        .toString();
  }

  /**
   * Streaming inference in Anthropic Messages API format. Each emitted element is a complete SSE
   * frame ({@code event: <name>\ndata: <json>\n\n}) — message_start, content_block_* events,
   * message_delta, message_stop. A failure before the first chunk surfaces as {@code onError} (so
   * HTTP adapters can still answer with an error envelope); a mid-stream failure becomes a terminal
   * {@code error} event followed by completion, mirroring the Go proxy.
   */
  public Flowable<String> anthropicMessagesStream(String anthropicRequestJson) {
    return anthropicMessagesStream(anthropicRequestJson, null);
  }

  /** Same as {@link #anthropicMessagesStream(String)}, with affinity headers. */
  public Flowable<String> anthropicMessagesStream(
      String anthropicRequestJson, Map<String, String> headers) {
    AnthropicMessages.Parsed request = AnthropicMessages.toEnvelope(anthropicRequestJson, true);
    return AnthropicMessages.toEventStream(
        delegate.stream(request.envelope.toString(), HeaderUtils.fromMap(headers)),
        request.model,
        request.toolChoiceNone);
  }

  /**
   * Builds the Anthropic error envelope JSON ({@code {"type":"error","error":{...}}}) for a failed
   * call, mirroring the Go proxy's writeSDKError mapping; pair with {@link
   * #anthropicErrorStatus(Throwable)} for the HTTP status.
   */
  public static String toAnthropicErrorJson(Throwable error, String requestId) {
    return AnthropicMessages.errorJson(error, requestId);
  }

  /** HTTP status matching {@link #toAnthropicErrorJson}: 400 for validation failures. */
  public static int anthropicErrorStatus(Throwable error) {
    return AnthropicMessages.errorStatus(error);
  }

  public static String toOpenAiErrorJson(Throwable error, String requestId) {
    String backendRequestId = CmaasErrors.requestIdFrom(error);
    if (!backendRequestId.isEmpty()) {
      requestId = backendRequestId;
    }
    return EncryptedInferenceTransformer.openAiErrorJson(
        CmaasErrors.statusFrom(error, 500),
        CmaasErrors.codeFrom(error),
        CmaasErrors.message(error),
        requestId);
  }

  // ------------------------------------------------------------------
  // Request conversion (OpenAI -> DashScope gateway envelope)
  // ------------------------------------------------------------------

  static final class ParsedRequest {
    final JsonObject envelope;
    final String model;
    final boolean legacyFunctions;

    ParsedRequest(JsonObject envelope, String model, boolean legacyFunctions) {
      this.envelope = envelope;
      this.model = model;
      this.legacyFunctions = legacyFunctions;
    }

    String envelopeJson() {
      return envelope.toString();
    }
  }

  static ParsedRequest parseRequest(String json, boolean stream) {
    JsonElement parsed;
    try {
      parsed = JsonParser.parseString(json);
    } catch (RuntimeException e) {
      throw new ValidationException("failed to parse request JSON: " + CmaasErrors.message(e), e);
    }
    if (parsed == null || !parsed.isJsonObject()) {
      throw new ValidationException("request is not a JSON object");
    }
    JsonObject openAi = parsed.getAsJsonObject();

    String model = stringField(openAi, "model");
    if (model == null || model.isEmpty()) {
      throw new ValidationException("required model is missing");
    }
    JsonElement messages = openAi.get("messages");
    if (messages == null || !messages.isJsonArray()) {
      throw new ValidationException("you must provide a messages parameter");
    }
    // Client-side validation mirrors the Go proxy's validation.go: message shapes and inbound
    // tool_calls first, then numeric/semantic ranges. Invalid requests fail here with a
    // field-level 400 instead of round-tripping into the enclave and surfacing the gateway's
    // generic "Required parameter(s) missing or invalid" fallback.
    JsonArray normalizedMessages =
        normalizeSystemMessages(normalizeAndValidateMessages(messages.getAsJsonArray()));
    validateSemantics(openAi, normalizedMessages, stream);

    // Only explicitly supported fields are copied. This is deliberately an allowlist: an unknown
    // OpenAI extension must never be silently forwarded in plaintext through a confidential client.
    JsonObject parameters = new JsonObject();
    for (String key : PASSTHROUGH_PARAMETERS) {
      copyIfPresent(openAi, parameters, key);
    }
    // Go parity: top_logprobs is only forwarded together with logprobs=true; on its own it is
    // silently dropped by the Go proxy (applyChatParameters).
    if (!Boolean.TRUE.equals(optionalBool(openAi, "logprobs"))) {
      parameters.remove("top_logprobs");
    }

    JsonElement maxTokens =
        firstPresent(openAi, "max_completion_tokens", "max_tokens", "max_length");
    if (maxTokens != null) {
      parameters.add("max_tokens", maxTokens.deepCopy());
    }
    JsonElement thinkingBudget = firstPresent(openAi, "thinking_token_budget", "thinking_budget");
    if (thinkingBudget != null) {
      parameters.add("thinking_token_budget", thinkingBudget.deepCopy());
    }
    normalizeStops(openAi, parameters);
    normalizeChatTemplateKwargs(openAi, parameters);
    mergeEnableThinking(openAi, parameters);

    boolean hasTools = hasValue(openAi.get("tools"));
    boolean hasFunctions = hasValue(openAi.get("functions"));
    if (hasTools && hasFunctions) {
      throw new ValidationException("cannot specify both 'tools' and 'functions'");
    }
    boolean legacyFunctions = false;
    if (hasFunctions) {
      parameters.add("tools", legacyFunctionsToTools(openAi.get("functions")));
      legacyFunctions = true;
      if (hasValue(openAi.get("function_call"))) {
        parameters.add("tool_choice", legacyFunctionCallToToolChoice(openAi.get("function_call")));
      }
    } else {
      if (hasTools) {
        parameters.add("tools", normalizeTools(openAi.get("tools")));
      }
      if (hasValue(openAi.get("tool_choice"))) {
        JsonElement toolChoice = normalizeToolChoice(openAi.get("tool_choice"));
        // Go: validateToolChoice runs once both sides are normalized, so the existence check sees
        // exactly the tools that will be sent. The legacy functions branch above keeps Go's
        // behavior: a function_call converted to tool_choice is not validated against the list.
        validateToolChoiceAgainstTools(toolChoice, parameters.get("tools"));
        parameters.add("tool_choice", toolChoice);
      }
      if (hasValue(openAi.get("function_call"))) {
        throw new ValidationException("function_call requires functions");
      }
    }

    if (stream) {
      copyIfPresent(openAi, parameters, "stream_options");
    }
    parameters.addProperty("stream", stream);

    JsonObject input = new JsonObject();
    input.add("messages", normalizedMessages);

    JsonObject envelope = new JsonObject();
    envelope.addProperty("model", model);
    envelope.add("input", input);
    envelope.add("parameters", parameters);
    return new ParsedRequest(envelope, model, legacyFunctions);
  }

  private static void copyIfPresent(JsonObject source, JsonObject target, String key) {
    JsonElement value = source.get(key);
    if (hasValue(value)) {
      target.add(key, value.deepCopy());
    }
  }

  private static JsonElement firstPresent(JsonObject source, String... keys) {
    for (String key : keys) {
      JsonElement value = source.get(key);
      if (hasValue(value)) {
        return value;
      }
    }
    return null;
  }

  private static boolean hasValue(JsonElement value) {
    return value != null && !value.isJsonNull();
  }

  private static JsonArray legacyFunctionsToTools(JsonElement functions) {
    if (!functions.isJsonArray()) {
      throw new ValidationException("functions must be an array");
    }
    JsonArray tools = new JsonArray();
    int index = 0;
    for (JsonElement function : functions.getAsJsonArray()) {
      if (!function.isJsonObject()) {
        throw new ValidationException("functions[" + index + "] must be an object");
      }
      String name = stringField(function.getAsJsonObject(), "name");
      if (name == null || name.isEmpty()) {
        throw new ValidationException("functions[" + index + "].name is required");
      }
      JsonObject tool = new JsonObject();
      tool.addProperty("type", "function");
      tool.add(
          "function", normalizeFunction(function.getAsJsonObject(), "functions[" + index + "]"));
      tools.add(tool);
      index++;
    }
    return tools;
  }

  static JsonArray normalizeTools(JsonElement toolsElement) {
    if (!toolsElement.isJsonArray()) {
      throw new ValidationException("tools must be an array");
    }
    JsonArray tools = new JsonArray();
    int index = 0;
    for (JsonElement toolElement : toolsElement.getAsJsonArray()) {
      if (!toolElement.isJsonObject()) {
        throw new ValidationException("tools[" + index + "] must be an object");
      }
      JsonObject source = toolElement.getAsJsonObject();
      String type = stringField(source, "type");
      if (!"function".equals(type)) {
        throw new ValidationException("tools[" + index + "].type must be 'function'");
      }
      JsonElement function = source.get("function");
      if (function == null || !function.isJsonObject()) {
        throw new ValidationException("tools[" + index + "].function must be an object");
      }
      JsonObject tool = new JsonObject();
      tool.addProperty("type", "function");
      tool.add(
          "function",
          normalizeFunction(function.getAsJsonObject(), "tools[" + index + "].function"));
      tools.add(tool);
      index++;
    }
    return tools;
  }

  private static JsonObject normalizeFunction(JsonObject source, String field) {
    String name = stringField(source, "name");
    if (name == null || name.isEmpty()) {
      throw new ValidationException(field + ".name is required");
    }
    JsonObject function = new JsonObject();
    function.addProperty("name", name);
    copyIfPresent(source, function, "description");
    copyIfPresent(source, function, "parameters");
    return function;
  }

  static JsonElement normalizeToolChoice(JsonElement toolChoice) {
    if (toolChoice.isJsonPrimitive() && toolChoice.getAsJsonPrimitive().isString()) {
      String value = toolChoice.getAsString();
      if (!"auto".equals(value) && !"none".equals(value) && !"required".equals(value)) {
        throw new ValidationException("tool_choice string must be 'auto', 'none', or 'required'");
      }
      return toolChoice.deepCopy();
    }
    if (!toolChoice.isJsonObject()) {
      throw new ValidationException("tool_choice must be a string or object");
    }
    JsonObject source = toolChoice.getAsJsonObject();
    String type = stringField(source, "type");
    if (!"function".equals(type)) {
      throw new ValidationException("tool_choice.type must be 'function'");
    }
    JsonElement functionElement = source.get("function");
    if (functionElement == null || !functionElement.isJsonObject()) {
      throw new ValidationException("tool_choice.function must be an object");
    }
    String name = stringField(functionElement.getAsJsonObject(), "name");
    if (name == null || name.isEmpty()) {
      throw new ValidationException("tool_choice.function.name is required");
    }
    JsonObject function = new JsonObject();
    function.addProperty("name", name);
    JsonObject normalized = new JsonObject();
    normalized.addProperty("type", "function");
    normalized.add("function", function);
    return normalized;
  }

  /**
   * Go: validateToolChoice — an object-form tool_choice must reference a function actually present
   * in the final normalized tools list; without tools there is nothing to reference, so the object
   * form is rejected as well. The string form is already fully validated by {@link
   * #normalizeToolChoice} and gets no additional tools-dependent restriction.
   */
  static void validateToolChoiceAgainstTools(JsonElement toolChoice, JsonElement tools) {
    if (toolChoice == null || !toolChoice.isJsonObject()) {
      return;
    }
    JsonElement functionElement = toolChoice.getAsJsonObject().get("function");
    if (functionElement == null || !functionElement.isJsonObject()) {
      return;
    }
    String name = stringField(functionElement.getAsJsonObject(), "name");
    if (name == null || name.isEmpty()) {
      return;
    }
    if (tools != null && tools.isJsonArray()) {
      for (JsonElement toolElement : tools.getAsJsonArray()) {
        if (!toolElement.isJsonObject()) {
          continue;
        }
        JsonElement toolFunction = toolElement.getAsJsonObject().get("function");
        if (toolFunction != null
            && toolFunction.isJsonObject()
            && name.equals(stringField(toolFunction.getAsJsonObject(), "name"))) {
          return;
        }
      }
    }
    throw new ValidationException(
        "tool_choice references function \"" + name + "\" not present in tools");
  }

  private static JsonElement legacyFunctionCallToToolChoice(JsonElement functionCall) {
    if (functionCall.isJsonPrimitive() && functionCall.getAsJsonPrimitive().isString()) {
      String value = functionCall.getAsString();
      if (!"auto".equals(value) && !"none".equals(value)) {
        throw new ValidationException("function_call string must be 'auto' or 'none'");
      }
      return functionCall.deepCopy();
    }
    if (!functionCall.isJsonObject()) {
      throw new ValidationException("function_call must be a string or object");
    }
    String name = stringField(functionCall.getAsJsonObject(), "name");
    if (name == null || name.isEmpty()) {
      throw new ValidationException("function_call.name is required");
    }
    JsonObject function = new JsonObject();
    function.addProperty("name", name);
    JsonObject choice = new JsonObject();
    choice.addProperty("type", "function");
    choice.add("function", function);
    return choice;
  }

  private static void normalizeStops(JsonObject openAi, JsonObject parameters) {
    JsonElement stop = openAi.get("stop");
    JsonArray stopStrings = new JsonArray();
    JsonArray stopTokenIds = new JsonArray();
    if (hasValue(stop)) {
      if (stop.isJsonArray()) {
        for (JsonElement value : stop.getAsJsonArray()) {
          addStopValue(value, stopStrings, stopTokenIds);
        }
      } else {
        addStopValue(stop, stopStrings, stopTokenIds);
      }
      if (stopStrings.size() > 0 && stopTokenIds.size() > 0) {
        throw new ValidationException("stop must not mix strings and token ids");
      }
    }
    JsonElement explicitTokenIds = openAi.get("stop_token_ids");
    if (hasValue(explicitTokenIds)) {
      if (!explicitTokenIds.isJsonArray()) {
        throw new ValidationException("stop_token_ids must be an array");
      }
      for (JsonElement value : explicitTokenIds.getAsJsonArray()) {
        addTokenId(value, stopTokenIds);
      }
    }
    JsonElement stopWords = openAi.get("stop_words");
    if (hasValue(stopWords)) {
      if (!stopWords.isJsonArray()) {
        throw new ValidationException("stop_words must be an array");
      }
      int index = 0;
      for (JsonElement value : stopWords.getAsJsonArray()) {
        if (!value.isJsonObject()) {
          throw new ValidationException("stop_words[" + index + "] must be an object");
        }
        JsonObject item = value.getAsJsonObject();
        String stopString = stringField(item, "stop_str");
        String mode = stringField(item, "mode");
        if (stopString == null || stopString.isEmpty()) {
          throw new ValidationException("stop_words[" + index + "].stop_str is required");
        }
        if (!"exclude".equals(mode)) {
          throw new ValidationException("stop_words[" + index + "].mode must be 'exclude'");
        }
        if (!containsString(stopStrings, stopString)) {
          stopStrings.add(stopString);
        }
        index++;
      }
    }
    if (stopStrings.size() > 0) {
      parameters.add("stop", stopStrings);
    }
    if (stopTokenIds.size() > 0) {
      parameters.add("stop_token_ids", stopTokenIds);
    }
  }

  private static void addStopValue(JsonElement value, JsonArray strings, JsonArray tokenIds) {
    if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
      strings.add(value.getAsString());
      return;
    }
    addTokenId(value, tokenIds);
  }

  private static void addTokenId(JsonElement value, JsonArray tokenIds) {
    if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
      throw new ValidationException("stop token id must be an integer");
    }
    int tokenId;
    try {
      tokenId = value.getAsInt();
    } catch (RuntimeException e) {
      throw new ValidationException("stop token id must be an integer", e);
    }
    if (tokenId < 0 || value.getAsDouble() != tokenId) {
      throw new ValidationException("stop token id must be a non-negative integer");
    }
    tokenIds.add(tokenId);
  }

  private static boolean containsString(JsonArray array, String expected) {
    for (JsonElement value : array) {
      if (value.isJsonPrimitive() && expected.equals(value.getAsString())) {
        return true;
      }
    }
    return false;
  }

  private static void normalizeChatTemplateKwargs(JsonObject openAi, JsonObject parameters) {
    JsonElement raw = openAi.get("chat_template_kwargs");
    if (!hasValue(raw)) {
      return;
    }
    if (!raw.isJsonObject()) {
      throw new ValidationException("chat_template_kwargs must be an object");
    }
    JsonObject source = raw.getAsJsonObject();
    JsonObject normalized = new JsonObject();

    JsonElement enableThinking = source.get("enable_thinking");
    if (hasValue(enableThinking)) {
      if (!enableThinking.isJsonPrimitive() || !enableThinking.getAsJsonPrimitive().isBoolean()) {
        throw new ValidationException("chat_template_kwargs.enable_thinking must be boolean");
      }
      normalized.add("enable_thinking", enableThinking.deepCopy());
    }

    JsonElement thinking = source.get("thinking");
    if (hasValue(thinking)) {
      if (!thinking.isJsonPrimitive() || !thinking.getAsJsonPrimitive().isBoolean()) {
        throw new ValidationException("chat_template_kwargs.thinking must be boolean");
      }
      normalized.add("thinking", thinking.deepCopy());
    }

    JsonElement kwargsReasoningEffort = source.get("reasoning_effort");
    if (hasValue(kwargsReasoningEffort)) {
      if (!kwargsReasoningEffort.isJsonPrimitive()
          || !kwargsReasoningEffort.getAsJsonPrimitive().isString()) {
        throw new ValidationException("chat_template_kwargs.reasoning_effort must be a string");
      }
      JsonElement topLevelReasoningEffort = parameters.get("reasoning_effort");
      if (hasValue(topLevelReasoningEffort)
          && !topLevelReasoningEffort.getAsString().equals(kwargsReasoningEffort.getAsString())) {
        throw new ValidationException(
            "reasoning_effort conflicts with chat_template_kwargs.reasoning_effort");
      }
      parameters.add("reasoning_effort", kwargsReasoningEffort.deepCopy());
    }

    // Only the keys in Inference.CHAT_TEMPLATE_KWARG_KEYS survive; every other chat-template kwarg
    // is deliberately dropped. This object is plaintext on the wire, so treating it as an open
    // extension map would create a confidentiality bypass. Fail closed: with nothing allowlisted
    // left the whole object is removed rather than left as-is.
    if (normalized.size() > 0) {
      parameters.add("chat_template_kwargs", normalized);
    } else {
      parameters.remove("chat_template_kwargs");
    }
  }

  private static void mergeEnableThinking(JsonObject openAi, JsonObject parameters) {
    JsonElement enableThinking = openAi.get("enable_thinking");
    if (!hasValue(enableThinking)) {
      return;
    }
    if (!enableThinking.isJsonPrimitive() || !enableThinking.getAsJsonPrimitive().isBoolean()) {
      throw new ValidationException("enable_thinking must be boolean");
    }
    JsonObject kwargs;
    JsonElement existing = parameters.get("chat_template_kwargs");
    if (existing == null || existing.isJsonNull()) {
      kwargs = new JsonObject();
      parameters.add("chat_template_kwargs", kwargs);
    } else if (existing.isJsonObject()) {
      kwargs = existing.getAsJsonObject();
    } else {
      throw new ValidationException("chat_template_kwargs must be an object");
    }
    JsonElement configured = kwargs.get("enable_thinking");
    if (hasValue(configured) && configured.getAsBoolean() != enableThinking.getAsBoolean()) {
      throw new ValidationException(
          "enable_thinking conflicts with chat_template_kwargs.enable_thinking");
    }
    kwargs.add("enable_thinking", enableThinking.deepCopy());
  }

  // ------------------------------------------------------------------
  // Client-side request validation (port of the Go proxy's validation.go)
  // ------------------------------------------------------------------

  private static final Set<String> VALID_ROLES =
      new HashSet<>(Arrays.asList("system", "assistant", "user", "tool", "function"));

  /**
   * Validates inbound message shapes and returns a normalized copy. Mirrors the Go proxy's
   * validateInboundToolCalls / validateInboundMessageContent plus its role and reasoning_content
   * placement checks. A bare string inside a content array is normalized to a text part, matching
   * the ModelStudio compatibility shorthand accepted by the Go proxy.
   */
  private static JsonArray normalizeAndValidateMessages(JsonArray messages) {
    JsonArray normalized = new JsonArray();
    for (int i = 0; i < messages.size(); i++) {
      JsonElement element = messages.get(i);
      if (!element.isJsonObject()) {
        throw new ValidationException("messages[" + i + "] must be an object");
      }
      JsonObject message = element.getAsJsonObject().deepCopy();
      String role = stringField(message, "role");
      if (role == null || !VALID_ROLES.contains(role)) {
        throw new ValidationException(
            "messages["
                + i
                + "].role must be one of ['system', 'assistant', 'user', 'tool', 'function']");
      }
      JsonElement reasoning = message.get("reasoning_content");
      if (hasValue(reasoning)
          && reasoning.isJsonPrimitive()
          && !reasoning.getAsString().isEmpty()
          && !"assistant".equals(role)) {
        throw new ValidationException(
            "messages[" + i + "].reasoning_content is only supported for assistant messages");
      }
      JsonElement content = message.get("content");
      if (hasValue(content)) {
        if (content.isJsonArray()) {
          JsonArray parts = new JsonArray();
          for (JsonElement part : content.getAsJsonArray()) {
            if (part.isJsonPrimitive() && part.getAsJsonPrimitive().isString()) {
              JsonObject textPart = new JsonObject();
              textPart.addProperty("type", "text");
              textPart.addProperty("text", part.getAsString());
              parts.add(textPart);
            } else if (part.isJsonObject()) {
              parts.add(part);
            } else {
              throw new ValidationException(
                  "if content is list. item must be dict (messages." + i + ".content)");
            }
          }
          message.add("content", parts);
        } else if (!content.isJsonPrimitive() || !content.getAsJsonPrimitive().isString()) {
          throw new ValidationException(
              "messages." + i + ".content input should be a valid string or list");
        }
      }
      validateInboundToolCalls(message, i);
      normalized.add(message);
    }
    return normalized;
  }

  private static void validateInboundToolCalls(JsonObject message, int index) {
    JsonElement toolCalls = message.get("tool_calls");
    if (!hasValue(toolCalls)) {
      return;
    }
    if (!toolCalls.isJsonArray()) {
      throw new ValidationException("messages[" + index + "].tool_calls must be an array");
    }
    JsonArray calls = toolCalls.getAsJsonArray();
    for (int j = 0; j < calls.size(); j++) {
      JsonElement call = calls.get(j);
      JsonElement fn = call.isJsonObject() ? call.getAsJsonObject().get("function") : null;
      if (fn == null || fn.isJsonNull()) {
        throw new ValidationException(
            "messages[" + index + "].tool_calls[" + j + "].function is required");
      }
      if (!fn.isJsonObject()) {
        throw new ValidationException(
            "messages[" + index + "].tool_calls[" + j + "].function must be an object");
      }
      JsonObject fnObj = fn.getAsJsonObject();
      if (!fnObj.has("name") || fnObj.get("name").isJsonNull()) {
        throw new ValidationException(
            "messages[" + index + "].tool_calls[" + j + "].function.name is required");
      }
      String name = stringField(fnObj, "name");
      if (name == null || name.trim().isEmpty()) {
        throw new ValidationException(
            "messages["
                + index
                + "].tool_calls["
                + j
                + "].function.name must be a non-empty string");
      }
      if (!fnObj.has("arguments")) {
        throw new ValidationException(
            "<400> InternalError.Algo.InvalidParameter: If tool_calls are present in the message,"
                + " function.arguments must be defined. (messages["
                + index
                + "].tool_calls["
                + j
                + "])");
      }
    }
  }

  /**
   * Merges all system messages into a single leading system message, mirroring the Go proxy's
   * normalizeSystemMessages: backends require one leading system instruction, while OpenAI accepts
   * system messages anywhere in the sequence. System messages carrying tool calls or non-text
   * content parts are rejected.
   */
  private static JsonArray normalizeSystemMessages(JsonArray messages) {
    StringBuilder systemText = new StringBuilder();
    JsonArray nonSystem = new JsonArray();
    for (int i = 0; i < messages.size(); i++) {
      JsonObject message = messages.get(i).getAsJsonObject();
      if (!"system".equals(stringField(message, "role"))) {
        nonSystem.add(message);
        continue;
      }
      JsonElement toolCallId = message.get("tool_call_id");
      JsonElement toolCalls = message.get("tool_calls");
      if (hasValue(toolCallId)
          || (toolCalls != null
              && toolCalls.isJsonArray()
              && toolCalls.getAsJsonArray().size() > 0)) {
        throw new ValidationException(
            "messages." + i + ": system message cannot contain tool calls");
      }
      JsonElement content = message.get("content");
      if (!hasValue(content)) {
        continue;
      }
      if (content.isJsonArray()) {
        JsonArray parts = content.getAsJsonArray();
        for (int j = 0; j < parts.size(); j++) {
          JsonElement part = parts.get(j);
          String partType =
              part.isJsonObject() ? stringField(part.getAsJsonObject(), "type") : null;
          if (!"text".equals(partType)) {
            throw new ValidationException(
                "messages." + i + ".content." + j + ": system content part must be text");
          }
          String text = stringField(part.getAsJsonObject(), "text");
          if (text != null) {
            appendSystemText(systemText, text);
          }
        }
      } else {
        String text = content.getAsString();
        if (!text.isEmpty()) {
          appendSystemText(systemText, text);
        }
      }
    }
    if (systemText.length() == 0) {
      return nonSystem;
    }
    JsonObject system = new JsonObject();
    system.addProperty("role", "system");
    system.addProperty("content", systemText.toString());
    JsonArray out = new JsonArray();
    out.add(system);
    for (JsonElement element : nonSystem) {
      out.add(element);
    }
    return out;
  }

  private static void appendSystemText(StringBuilder target, String text) {
    if (target.length() > 0) {
      target.append("\n\n");
    }
    target.append(text);
  }

  /** Numeric and cross-field checks mirroring the Go proxy's validateChatRequestSemantics. */
  private static void validateSemantics(JsonObject openAi, JsonArray messages, boolean stream) {
    Integer n = optionalInt(openAi, "n");
    if (n != null && n <= 0) {
      throw new ValidationException("n must be a positive integer");
    }
    Integer maxTokens = optionalInt(openAi, "max_tokens");
    if (maxTokens != null && maxTokens <= 0) {
      throw new ValidationException("max_tokens must be a positive integer");
    }
    Integer maxLength = optionalInt(openAi, "max_length");
    if (maxLength != null && maxLength <= 0) {
      throw new ValidationException("max_length must be a positive integer");
    }
    Integer maxCompletionTokens = optionalInt(openAi, "max_completion_tokens");
    if (maxCompletionTokens != null && maxCompletionTokens <= 0) {
      throw new ValidationException(
          "<400> InternalError.Algo.InvalidParameter: max_completion_tokens must be a positive"
              + " integer");
    }
    Integer thinkingBudget = firstInt(openAi, "thinking_budget", "thinking_token_budget");
    if (thinkingBudget != null && thinkingBudget <= 0) {
      throw new ValidationException(
          "<400> InternalError.Algo.InvalidParameter: thinking_budget must be a positive integer");
    }
    Long seed = optionalLong(openAi, "seed");
    if (seed != null && (seed < 0 || seed > 2147483647L)) {
      throw new ValidationException(
          "<400> InternalError.Algo.InvalidParameter: Range of seed should be [0, 2147483647]");
    }
    Long topK = optionalLong(openAi, "top_k");
    if (topK != null && topK < 0) {
      throw new ValidationException("top_k must be a non-negative integer");
    }
    Integer topLogprobs = optionalInt(openAi, "top_logprobs");
    if (topLogprobs != null && (topLogprobs < 0 || topLogprobs > 5)) {
      throw new ValidationException(
          "<400> InternalError.Algo.InvalidParameter: Range of top_logprobs should be [0, 5]");
    }
    Double temperature = optionalNumber(openAi, "temperature");
    if (temperature != null && (temperature < 0 || temperature > 2)) {
      throw new ValidationException("temperature must be between 0 and 2");
    }
    Double topP = optionalNumber(openAi, "top_p");
    if (topP != null && (topP <= 0 || topP > 1)) {
      throw new ValidationException("'top_p' must be in (0.0, 1.0]");
    }
    if (hasValue(openAi.get("stream_options")) && !stream) {
      throw new ValidationException("stream_options can only be set when stream is true");
    }
    Boolean logprobs = optionalBool(openAi, "logprobs");
    if (Boolean.TRUE.equals(logprobs) && n != null && n > 1) {
      throw new ValidationException(
          "<400> InternalError.Algo.InvalidParameter: The n parameter must be 1");
    }
    Boolean enableThinking = effectiveEnableThinking(openAi);
    if (Boolean.TRUE.equals(enableThinking)) {
      if (n != null && n > 1) {
        throw new ValidationException(
            "<400> InternalError.Algo.InvalidParameter: The n parameter must be 1 when"
                + " enable_thinking is true");
      }
      if (thinkingBudget != null) {
        String field = null;
        Integer maxOutputTokens = null;
        if (maxCompletionTokens != null) {
          field = "max_completion_tokens";
          maxOutputTokens = maxCompletionTokens;
        } else if (maxTokens != null) {
          field = "max_tokens";
          maxOutputTokens = maxTokens;
        } else if (maxLength != null) {
          field = "max_length";
          maxOutputTokens = maxLength;
        }
        if (maxOutputTokens != null && maxOutputTokens <= thinkingBudget) {
          throw new ValidationException(
              "<400> InternalError.Algo.InvalidParameter: "
                  + field
                  + " must be greater than thinking_budget when enable_thinking is true");
        }
      }
      if (thinkingModeRejectsToolChoice(openAi.get("tool_choice"))) {
        throw new ValidationException(
            "<400> InternalError.Algo.InvalidParameter: The tool_choice parameter does not support"
                + " being set to required or object in thinking mode");
      }
    }
    validateResponseFormat(openAi.get("response_format"), messages);
  }

  private static Integer optionalInt(JsonObject obj, String field) {
    Long value = optionalLong(obj, field);
    if (value == null) {
      return null;
    }
    if (value > Integer.MAX_VALUE || value < Integer.MIN_VALUE) {
      // Out of int range: keep the value usable for range comparisons by clamping, matching the
      // Go proxy where an oversized integer simply fails any bound check it trips.
      return value > 0 ? Integer.MAX_VALUE : Integer.MIN_VALUE;
    }
    return value.intValue();
  }

  private static Integer firstInt(JsonObject obj, String... fields) {
    for (String field : fields) {
      Integer value = optionalInt(obj, field);
      if (value != null) {
        return value;
      }
    }
    return null;
  }

  private static Long optionalLong(JsonObject obj, String field) {
    JsonElement value = obj.get(field);
    if (!hasValue(value)) {
      return null;
    }
    if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
      throw new ValidationException(field + " must be an integer");
    }
    try {
      java.math.BigDecimal decimal =
          new java.math.BigDecimal(value.getAsString()).stripTrailingZeros();
      if (decimal.scale() > 0) {
        throw new ValidationException(field + " must be an integer");
      }
      // longValueExact throws ArithmeticException beyond long range (e.g. 1e23): reject with a
      // 400 like the Go proxy's unmarshal error instead of silently truncating the value.
      return decimal.longValueExact();
    } catch (NumberFormatException | ArithmeticException e) {
      throw new ValidationException(field + " must be an integer", e);
    }
  }

  private static Double optionalNumber(JsonObject obj, String field) {
    JsonElement value = obj.get(field);
    if (!hasValue(value)) {
      return null;
    }
    if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
      throw new ValidationException(field + " must be a number");
    }
    return value.getAsDouble();
  }

  private static Boolean optionalBool(JsonObject obj, String field) {
    JsonElement value = obj.get(field);
    if (!hasValue(value)) {
      return null;
    }
    if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) {
      throw new ValidationException(field + " must be a boolean");
    }
    return value.getAsBoolean();
  }

  private static Boolean effectiveEnableThinking(JsonObject openAi) {
    JsonElement enableThinking = openAi.get("enable_thinking");
    if (hasValue(enableThinking)) {
      if (!enableThinking.isJsonPrimitive() || !enableThinking.getAsJsonPrimitive().isBoolean()) {
        throw new ValidationException("enable_thinking must be boolean");
      }
      return enableThinking.getAsBoolean();
    }
    JsonElement kwargs = openAi.get("chat_template_kwargs");
    if (kwargs != null && kwargs.isJsonObject()) {
      JsonElement kwarg = kwargs.getAsJsonObject().get("enable_thinking");
      if (hasValue(kwarg) && kwarg.isJsonPrimitive() && kwarg.getAsJsonPrimitive().isBoolean()) {
        return kwarg.getAsBoolean();
      }
    }
    return null;
  }

  private static boolean thinkingModeRejectsToolChoice(JsonElement toolChoice) {
    if (!hasValue(toolChoice)) {
      return false;
    }
    if (toolChoice.isJsonPrimitive() && toolChoice.getAsJsonPrimitive().isString()) {
      return "required".equals(toolChoice.getAsString());
    }
    if (toolChoice.isJsonObject()) {
      JsonObject obj = toolChoice.getAsJsonObject();
      return obj.has("type") || obj.has("function");
    }
    return false;
  }

  /** Port of the Go proxy's validateResponseFormat. */
  private static void validateResponseFormat(JsonElement raw, JsonArray messages) {
    if (!hasValue(raw)) {
      return;
    }
    if (!raw.isJsonObject()) {
      throw new ValidationException(
          "<400> InternalError.Algo.InvalidParameter: Unknown format of response_format,"
              + " response_format should be a dict, includes 'type' and an optional key"
              + " 'json_schema'. The response_format type from user is <"
              + pythonTypeOf(raw)
              + ">.");
    }
    JsonObject obj = raw.getAsJsonObject();
    JsonElement type = obj.get("type");
    if (!hasValue(type)) {
      throw new ValidationException("response_format.type is required");
    }
    if (!type.isJsonPrimitive() || !type.getAsJsonPrimitive().isString()) {
      throw new ValidationException("response_format.type must be a string");
    }
    String typ = type.getAsString();
    if (!"json_schema".equals(typ) && hasValue(obj.get("json_schema"))) {
      throw new ValidationException(
          "<400> InternalError.Algo.InvalidParameter: Unknown parameter:"
              + " 'response_format.json_schema'. 'response_format.json_schema' cannot be provided"
              + " when 'response_format.type' is '"
              + typ
              + "'.");
    }
    switch (typ) {
      case "text":
        return;
      case "json_object":
        if (!messagesContainJson(messages)) {
          throw new ValidationException(
              "'messages' must contain the word 'json' in some form, to use 'response_format' of"
                  + " type 'json_object'");
        }
        return;
      case "json_schema":
        JsonElement schema = obj.get("json_schema");
        if (!hasValue(schema)) {
          throw new ValidationException(
              "response_format.json_schema is required when response_format.type is json_schema");
        }
        if (!schema.isJsonObject()) {
          throw new ValidationException("response_format.json_schema must be a valid dictionary");
        }
        return;
      default:
        throw new ValidationException(
            "<400> InternalError.Algo.InvalidParameter: 'response_format.type' Invalid value: '"
                + typ
                + "'. Supported values are: 'json_object' and 'text'.");
    }
  }

  private static boolean messagesContainJson(JsonArray messages) {
    for (JsonElement element : messages) {
      if (!element.isJsonObject()) {
        continue;
      }
      JsonElement content = element.getAsJsonObject().get("content");
      if (content == null) {
        continue;
      }
      if (content.isJsonPrimitive() && content.getAsJsonPrimitive().isString()) {
        if (content.getAsString().toLowerCase(java.util.Locale.ROOT).contains("json")) {
          return true;
        }
      } else if (content.isJsonArray()) {
        for (JsonElement part : content.getAsJsonArray()) {
          if (part.isJsonObject()) {
            JsonElement text = part.getAsJsonObject().get("text");
            if (text != null
                && text.isJsonPrimitive()
                && text.getAsString().toLowerCase(java.util.Locale.ROOT).contains("json")) {
              return true;
            }
          }
        }
      }
    }
    return false;
  }

  /** Python-style type name for error messages, mirroring the Go proxy's pythonTypeOf. */
  private static String pythonTypeOf(JsonElement value) {
    if (value == null || value.isJsonNull()) {
      return "class 'NoneType'";
    }
    if (value.isJsonObject()) {
      return "class 'dict'";
    }
    if (value.isJsonArray()) {
      return "class 'list'";
    }
    if (value.isJsonPrimitive()) {
      JsonPrimitive primitive = value.getAsJsonPrimitive();
      if (primitive.isString()) {
        return "class 'str'";
      }
      if (primitive.isBoolean()) {
        return "class 'bool'";
      }
      double d = primitive.getAsDouble();
      if (d == Math.floor(d) && !Double.isInfinite(d)) {
        return "class 'int'";
      }
      return "class 'float'";
    }
    return "class 'NoneType'";
  }

  // ------------------------------------------------------------------
  // Response conversion (decrypted gateway frame -> OpenAI object)
  // ------------------------------------------------------------------

  static JsonObject toCompletion(String json, ParsedRequest request) {
    JsonObject result = toCompletion(json, request.model, false);
    normalizeChoices(result.getAsJsonArray("choices"), request, false, new java.util.HashMap<>());
    if (request.legacyFunctions) mapLegacyFunctionCalls(result.getAsJsonArray("choices"));
    return result;
  }

  /** Response state is per subscription/body, never shared across requests or retries. */
  static final class OpenAiStreamState {
    private final ParsedRequest request;
    private final long created = Instant.now().getEpochSecond();
    private final Map<String, String> toolIds = new java.util.HashMap<>();
    private final JsonObject usage = new JsonObject();
    private JsonObject last;
    private boolean usageEmitted;

    OpenAiStreamState(ParsedRequest request) {
      this.request = request;
      usage.addProperty("prompt_tokens", 0);
      usage.addProperty("completion_tokens", 0);
      usage.addProperty("total_tokens", 0);
      last = toChunk("{}", request.model, false);
      last.addProperty("created", created);
    }

    JsonObject chunk(String frame) {
      JsonObject chunk = toChunk(frame, request.model, false);
      chunk.addProperty("created", created);
      JsonElement latest = chunk.remove("usage");
      if (latest != null && latest.isJsonObject()) {
        for (Map.Entry<String, JsonElement> entry : latest.getAsJsonObject().entrySet()) {
          usage.add(entry.getKey(), entry.getValue());
        }
      }
      normalizeChoices(chunk.getAsJsonArray("choices"), request, true, toolIds);
      if (request.legacyFunctions) mapLegacyFunctionCalls(chunk.getAsJsonArray("choices"));
      last = chunk;
      return chunk;
    }

    JsonObject finishUsage() {
      JsonObject parameters = request.envelope.getAsJsonObject("parameters");
      JsonObject opts = objectField(parameters, "stream_options");
      boolean include = opts == null || Boolean.TRUE.equals(optionalBool(opts, "include_usage"));
      if (usageEmitted || !include) return null;
      usageEmitted = true;
      JsonObject chunk = last.deepCopy();
      chunk.add("choices", new JsonArray());
      chunk.add("usage", usage);
      return chunk;
    }
  }

  private static void normalizeChoices(
      JsonArray choices, ParsedRequest request, boolean stream, Map<String, String> toolIds) {
    JsonObject parameters = request.envelope.getAsJsonObject("parameters");
    JsonElement toolChoice = parameters.get("tool_choice");
    boolean none =
        toolChoice != null
            && toolChoice.isJsonPrimitive()
            && "none".equals(toolChoice.getAsString());
    boolean single = Boolean.FALSE.equals(optionalBool(parameters, "parallel_tool_calls"));
    Integer limit =
        parameters.has("top_logprobs") ? parameters.get("top_logprobs").getAsInt() : null;
    for (int i = 0; i < choices.size(); i++) {
      JsonObject choice = choices.get(i).getAsJsonObject();
      int choiceIndex = choice.has("index") ? choice.get("index").getAsInt() : i;
      JsonObject message = objectField(choice, stream ? "delta" : "message");
      if (message == null && stream) message = objectField(choice, "message");
      if (message != null) {
        JsonElement calls = message.get("tool_calls");
        if (none) {
          message.remove("tool_calls");
          message.remove("function_call");
        } else if (calls != null && calls.isJsonArray()) {
          JsonArray normalized = new JsonArray();
          for (int j = 0; j < calls.getAsJsonArray().size(); j++) {
            JsonObject call = calls.getAsJsonArray().get(j).getAsJsonObject();
            int index = stream && call.has("index") ? call.get("index").getAsInt() : j;
            if (single && index != 0) continue;
            JsonObject function = objectField(call, "function");
            if (stream
                && (function == null
                    || (emptyString(function.get("name"))
                        && emptyString(function.get("arguments"))))) continue;
            String key = choiceIndex + ":" + index;
            boolean first = !toolIds.containsKey(key);
            String id =
                emptyString(call.get("id")) ? toolIds.get(key) : call.get("id").getAsString();
            if (id == null) id = "call_" + java.util.UUID.randomUUID();
            toolIds.put(key, id);
            call.addProperty("index", index);
            call.addProperty("id", id);
            if (emptyString(call.get("type"))) call.addProperty("type", "function");
            if (first && function != null && !function.has("arguments"))
              function.addProperty("arguments", "");
            normalized.add(call);
          }
          message.add("tool_calls", normalized);
          if (!stream && normalized.size() > 0 && emptyString(choice.get("finish_reason"))) {
            choice.addProperty("finish_reason", "tool_calls");
          }
        }
      }
      if (none && choice.has("finish_reason") && !choice.get("finish_reason").isJsonNull()) {
        String reason = choice.get("finish_reason").getAsString();
        if ("tool_calls".equals(reason) || "function_call".equals(reason))
          choice.addProperty("finish_reason", "stop");
      }
      normalizeLogprobs(choice.get("logprobs"), limit);
    }
  }

  private static boolean emptyString(JsonElement value) {
    return value == null || value.isJsonNull() || value.getAsString().isEmpty();
  }

  private static double logprob(JsonElement value) {
    if (!value.isJsonObject()) return Double.NEGATIVE_INFINITY;
    JsonElement number = value.getAsJsonObject().get("logprob");
    return number != null && number.isJsonPrimitive() && number.getAsJsonPrimitive().isNumber()
        ? number.getAsDouble()
        : Double.NEGATIVE_INFINITY;
  }

  private static void normalizeLogprobs(JsonElement raw, Integer limit) {
    if (raw == null || !raw.isJsonObject()) return;
    JsonElement content = raw.getAsJsonObject().get("content");
    if (content == null || !content.isJsonArray()) return;
    for (JsonElement item : content.getAsJsonArray()) {
      if (!item.isJsonObject()) continue;
      JsonObject token = item.getAsJsonObject();
      JsonElement candidates = token.get("top_logprobs");
      if (candidates == null || !candidates.isJsonArray()) continue;
      java.util.List<JsonElement> sorted = new java.util.ArrayList<>();
      candidates.getAsJsonArray().forEach(sorted::add);
      sorted.sort((left, right) -> Double.compare(logprob(right), logprob(left)));
      int count = limit == null ? sorted.size() : Math.min(limit, sorted.size());
      JsonElement sampled = null;
      for (int i = count; i < sorted.size(); i++) {
        JsonElement value = sorted.get(i);
        if (!value.isJsonObject()) continue;
        JsonObject candidate = value.getAsJsonObject();
        if (java.util.Objects.equals(candidate.get("token"), token.get("token"))
            && java.util.Objects.equals(candidate.get("bytes"), token.get("bytes"))
            && logprob(candidate) == logprob(token)) sampled = candidate;
      }
      JsonArray top = new JsonArray();
      for (int i = 0; i < count; i++)
        top.add(i == count - 1 && sampled != null ? sampled : sorted.get(i));
      token.add("top_logprobs", top);
    }
  }

  static JsonObject toCompletion(
      String gatewayResponseJson, String model, boolean legacyFunctions) {
    JsonObject gateway = parseFrame(gatewayResponseJson, "gateway response");
    JsonObject completion = new JsonObject();
    completion.addProperty("id", requestIdOr(gateway, "chatcmpl"));
    completion.addProperty("object", "chat.completion");
    completion.addProperty("created", Instant.now().getEpochSecond());
    completion.addProperty("model", model);
    JsonArray choices = choicesOf(gateway);
    if (legacyFunctions) {
      mapLegacyFunctionCalls(choices);
    }
    completion.add("choices", choices);
    JsonElement usage = mapUsage(gateway.get("usage"));
    if (usage != null) {
      completion.add("usage", usage);
    }
    return completion;
  }

  static JsonObject toChunk(String frameJson, String model, boolean legacyFunctions) {
    JsonObject frame = parseFrame(frameJson, "stream frame");
    JsonObject chunk = new JsonObject();
    chunk.addProperty("id", requestIdOr(frame, "chatcmpl"));
    chunk.addProperty("object", "chat.completion.chunk");
    chunk.addProperty("created", Instant.now().getEpochSecond());
    chunk.addProperty("model", model);
    JsonArray choices = choicesOf(frame);
    if (legacyFunctions) {
      mapLegacyFunctionCalls(choices);
    }
    chunk.add("choices", choices);
    JsonElement usage = mapUsage(frame.get("usage"));
    if (usage != null) {
      chunk.add("usage", usage);
    }
    return chunk;
  }

  private static void mapLegacyFunctionCalls(JsonArray choices) {
    for (JsonElement choiceElement : choices) {
      if (!choiceElement.isJsonObject()) {
        continue;
      }
      JsonObject choice = choiceElement.getAsJsonObject();
      JsonObject message = objectField(choice, "message");
      if (message == null) {
        message = objectField(choice, "delta");
      }
      if (message != null) {
        JsonElement toolCalls = message.get("tool_calls");
        if (toolCalls != null
            && toolCalls.isJsonArray()
            && toolCalls.getAsJsonArray().size() > 0
            && toolCalls.getAsJsonArray().get(0).isJsonObject()) {
          JsonElement function =
              toolCalls.getAsJsonArray().get(0).getAsJsonObject().get("function");
          if (function != null && function.isJsonObject()) {
            message.add("function_call", function.deepCopy());
          }
          message.remove("tool_calls");
        }
      }
      JsonElement finishReason = choice.get("finish_reason");
      if (finishReason != null
          && finishReason.isJsonPrimitive()
          && "tool_calls".equals(finishReason.getAsString())) {
        choice.addProperty("finish_reason", "function_call");
      }
    }
  }

  private static JsonObject objectField(JsonObject object, String key) {
    JsonElement value = object.get(key);
    return value != null && value.isJsonObject() ? value.getAsJsonObject() : null;
  }

  private static JsonObject parseFrame(String json, String what) {
    JsonElement parsed;
    try {
      parsed = JsonParser.parseString(json);
    } catch (RuntimeException e) {
      throw CmaasErrors.of("failed to parse " + what + ": " + CmaasErrors.message(e), e);
    }
    if (parsed == null || !parsed.isJsonObject()) {
      throw CmaasErrors.of(what + " is not a JSON object");
    }
    return parsed.getAsJsonObject();
  }

  /**
   * Field allowlists for the decrypted gateway -> OpenAI response conversion, mirroring the Go
   * proxy's typed response structs. The gateway frame is decrypted inside the enclave boundary, so
   * anything not on these lists (DashScope-private fields such as {@code matched_stop}) must never
   * reach the client.
   */
  private static final Set<String> CHOICE_FIELDS =
      new HashSet<>(
          Arrays.asList("index", "message", "delta", "text", "finish_reason", "logprobs"));

  private static final Set<String> MESSAGE_FIELDS =
      new HashSet<>(
          Arrays.asList(
              "role",
              "content",
              "reasoning_content",
              "tool_calls",
              "tool_call_id",
              "function_call"));

  private static final Set<String> TOOL_CALL_FIELDS =
      new HashSet<>(Arrays.asList("index", "id", "type", "function"));

  private static final Set<String> FUNCTION_CALL_FIELDS =
      new HashSet<>(Arrays.asList("name", "arguments"));

  private static JsonArray choicesOf(JsonObject gatewayFrame) {
    JsonObject output = gatewayFrame.getAsJsonObject("output");
    if (output == null || !output.has("choices") || !output.get("choices").isJsonArray()) {
      return new JsonArray();
    }
    JsonArray sanitized = new JsonArray();
    for (JsonElement element : output.getAsJsonArray("choices")) {
      if (element.isJsonObject()) {
        sanitized.add(sanitizeChoice(element.getAsJsonObject()));
      }
    }
    return sanitized;
  }

  private static JsonObject sanitizeChoice(JsonObject choice) {
    JsonObject dst = new JsonObject();
    for (Map.Entry<String, JsonElement> entry : choice.entrySet()) {
      String key = entry.getKey();
      if (!CHOICE_FIELDS.contains(key)) {
        continue;
      }
      if (("message".equals(key) || "delta".equals(key)) && entry.getValue().isJsonObject()) {
        dst.add(key, sanitizeMessage(entry.getValue().getAsJsonObject()));
      } else {
        dst.add(key, entry.getValue().deepCopy());
      }
    }
    return dst;
  }

  private static JsonObject sanitizeMessage(JsonObject message) {
    JsonObject dst = new JsonObject();
    for (Map.Entry<String, JsonElement> entry : message.entrySet()) {
      String key = entry.getKey();
      if (!MESSAGE_FIELDS.contains(key)) {
        continue;
      }
      if ("tool_calls".equals(key) && entry.getValue().isJsonArray()) {
        dst.add(key, sanitizeToolCalls(entry.getValue().getAsJsonArray()));
      } else {
        dst.add(key, entry.getValue().deepCopy());
      }
    }
    return dst;
  }

  private static JsonArray sanitizeToolCalls(JsonArray toolCalls) {
    JsonArray dst = new JsonArray();
    for (JsonElement element : toolCalls) {
      if (!element.isJsonObject()) {
        continue;
      }
      JsonObject tc = new JsonObject();
      for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet()) {
        String key = entry.getKey();
        if (!TOOL_CALL_FIELDS.contains(key)) {
          continue;
        }
        if ("function".equals(key) && entry.getValue().isJsonObject()) {
          JsonObject fn = new JsonObject();
          for (Map.Entry<String, JsonElement> fnEntry :
              entry.getValue().getAsJsonObject().entrySet()) {
            if (FUNCTION_CALL_FIELDS.contains(fnEntry.getKey())) {
              fn.add(fnEntry.getKey(), fnEntry.getValue());
            }
          }
          tc.add("function", fn);
        } else {
          tc.add(key, entry.getValue());
        }
      }
      dst.add(tc);
    }
    return dst;
  }

  /**
   * Rebuilds the gateway usage object under the OpenAI names, mirroring the Go proxy's {@code
   * completionUsage}: {@code input_tokens} -> {@code prompt_tokens}, {@code output_tokens} ->
   * {@code completion_tokens}, {@code output_tokens_details} -> {@code completion_tokens_details};
   * {@code total_tokens} passes through unchanged. {@code input_tokens_details} is preserved and
   * merged into {@code prompt_tokens_details} with the Go SDK's precedence: unique keys of the
   * legacy {@code prompt_tokens_details} survive, a key present in both is overridden by {@code
   * input_tokens_details}. The merge is a re-classification only — token counts are never touched.
   * Any other gateway-private usage field is dropped. Returns null when there is no usage object or
   * it is empty.
   */
  private static JsonElement mapUsage(JsonElement usage) {
    if (usage == null || !usage.isJsonObject()) {
      return null;
    }
    JsonObject src = usage.getAsJsonObject();
    if (src.size() == 0) {
      return null;
    }
    JsonObject dst = new JsonObject();
    for (Map.Entry<String, JsonElement> entry : src.entrySet()) {
      String key = entry.getKey();
      if ("input_tokens".equals(key)) {
        dst.add("prompt_tokens", entry.getValue());
      } else if ("output_tokens".equals(key)) {
        dst.add("completion_tokens", entry.getValue());
      } else if ("output_tokens_details".equals(key)) {
        dst.add("completion_tokens_details", entry.getValue());
      } else if ("total_tokens".equals(key) || "prompt_tokens_details".equals(key)) {
        dst.add(key, entry.getValue().deepCopy());
      }
    }
    JsonElement inputDetails = src.get("input_tokens_details");
    if (inputDetails != null && inputDetails.isJsonObject()) {
      JsonObject merged = new JsonObject();
      JsonElement legacyDetails = dst.get("prompt_tokens_details");
      if (legacyDetails != null && legacyDetails.isJsonObject()) {
        for (Map.Entry<String, JsonElement> entry : legacyDetails.getAsJsonObject().entrySet()) {
          merged.add(entry.getKey(), entry.getValue());
        }
      }
      for (Map.Entry<String, JsonElement> entry : inputDetails.getAsJsonObject().entrySet()) {
        merged.add(entry.getKey(), entry.getValue());
      }
      dst.add("prompt_tokens_details", merged);
    }
    return dst;
  }

  private static String requestIdOr(JsonObject frame, String fallback) {
    JsonElement id = frame.get("request_id");
    if (id != null && id.isJsonPrimitive()) {
      String value = id.getAsString();
      if (!value.isEmpty()) {
        return value;
      }
    }
    return fallback;
  }

  private static String stringField(JsonObject obj, String key) {
    JsonElement el = obj.get(key);
    if (el == null || el.isJsonNull() || !el.isJsonPrimitive()) {
      return null;
    }
    return el.getAsString();
  }
}
