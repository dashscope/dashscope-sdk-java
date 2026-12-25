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

import com.alibaba.dashscope.errors.ApiStatusException;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import io.reactivex.BackpressureStrategy;
import io.reactivex.Flowable;
import io.reactivex.FlowableEmitter;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Anthropic Messages API ({@code /v1/messages}) translation, ported field-by-field from the Go
 * {@code cmd/anthropic-proxy}. Only the whitelisted request fields below are ever read; anything
 * else is either explicitly ignored (Anthropic platform conveniences) or rejected with a 400, so
 * unrecognized data can never leak into the confidential envelope. Responses are rebuilt from the
 * decrypted gateway envelope using only the fields the Go proxy surfaces.
 */
final class AnthropicMessages {

  private static final Logger LOG = LoggerFactory.getLogger(AnthropicMessages.class);

  private AnthropicMessages() {}

  // ---- field whitelist (Go: supportedMessagesRequestFields) ----
  private static final Set<String> SUPPORTED_FIELDS =
      new HashSet<>(
          Arrays.asList(
              "model",
              "messages",
              "max_tokens",
              "system",
              "temperature",
              "top_p",
              "top_k",
              "stop_sequences",
              "stream",
              "thinking",
              "tools",
              "tool_choice",
              "output_config"));

  /** Anthropic platform conveniences we accept but do not act on (Go logs + ignores). */
  private static final Set<String> PLATFORM_FIELDS =
      new HashSet<>(
          Arrays.asList(
              "container",
              "diagnostics",
              "inference_geo",
              "mcp_servers",
              "metadata",
              "output_format",
              "safeguards",
              "service_tier",
              "speed",
              "thread",
              "top_logprobs",
              "extra_body",
              "reasoning_effort",
              "custom",
              "context_management"));

  /** Result of translating a validated Anthropic request into a gateway envelope. */
  static final class Parsed {
    final JsonObject envelope;
    final String model;
    final boolean toolChoiceNone;

    Parsed(JsonObject envelope, String model, boolean toolChoiceNone) {
      this.envelope = envelope;
      this.model = model;
      this.toolChoiceNone = toolChoiceNone;
    }
  }

  // ==================================================================
  // Request side
  // ==================================================================

  /**
   * Validates an Anthropic Messages request and translates it into a gateway envelope. Validation
   * order and messages mirror the Go handler: field whitelist, output_config, type checks, model,
   * temperature/top_p ranges, max_tokens, messages, tools/tool_choice, effort, thinking.
   */
  static Parsed toEnvelope(String json, boolean stream) {
    JsonElement parsed;
    try {
      parsed = JsonParser.parseString(json);
    } catch (RuntimeException e) {
      throw new ValidationException("Request body format invalid");
    }
    if (parsed == null || !parsed.isJsonObject()) {
      throw new ValidationException("Request body format invalid");
    }
    JsonObject body = parsed.getAsJsonObject();

    validateRequestFields(body);
    JsonObject outputConfig = objectValue(body.get("output_config"));
    validateOutputConfig(outputConfig);

    // Type checks. Go surfaces json.UnmarshalTypeError specifically for top_k; every other field
    // type mismatch collapses to the generic "Request body format invalid".
    String model = stringOrNull(body.get("model"));
    if (hasValue(body.get("model")) && model == null) {
      throw new ValidationException("Request body format invalid");
    }
    Long maxTokens = longOrNull(body.get("max_tokens"));
    if (hasValue(body.get("max_tokens")) && maxTokens == null) {
      throw new ValidationException("max_tokens must be an integer");
    }
    Long topK = longOrNull(body.get("top_k"));
    if (hasValue(body.get("top_k")) && topK == null) {
      throw new ValidationException("Input should be a valid integer for field \"top_k\"");
    }
    Double temperature = doubleOrNull(body.get("temperature"));
    if (hasValue(body.get("temperature")) && temperature == null) {
      throw new ValidationException("Request body format invalid");
    }
    Double topP = doubleOrNull(body.get("top_p"));
    if (hasValue(body.get("top_p")) && topP == null) {
      throw new ValidationException("Request body format invalid");
    }
    JsonElement messagesEl = body.get("messages");
    if (hasValue(messagesEl) && !messagesEl.isJsonArray()) {
      throw new ValidationException("Request body format invalid");
    }

    if (model == null || model.trim().isEmpty()) {
      throw new ValidationException("model must be a non-empty string");
    }
    if (temperature != null && (temperature < 0 || temperature >= 2)) {
      throw new ValidationException(
          "Temperature should be in [0.0, 2.0), got " + goNumber(temperature));
    }
    if (topP != null && (topP < 0 || topP > 1)) {
      throw new ValidationException("top_p should be in [0.0, 1.0], got " + goNumber(topP));
    }
    if (maxTokens == null || maxTokens == 0) {
      throw new ValidationException(
          "<400> InternalError.Algo.InvalidParameter: Range of max_tokens should be greater than"
              + " 0");
    }
    if (maxTokens < 0) {
      throw new ValidationException(maxTokens + " is lesser than the minimum of 0 - 'max_tokens'");
    }

    JsonArray tools = null;
    ValidationException toolsError = null;
    try {
      tools = translateTools(body.get("tools"));
    } catch (ValidationException e) {
      toolsError = e;
    }
    Map<String, JsonObject> toolsByName = new HashMap<>();
    if (tools != null) {
      for (JsonElement tool : tools) {
        JsonObject definition = tool.getAsJsonObject().getAsJsonObject("function");
        toolsByName.put(definition.get("name").getAsString(), definition);
      }
    }
    // Keep tools errors deferred unless a message needs a definition to resolve a reference.
    final ValidationException deferredToolsError = toolsError;
    Function<String, JsonObject> lookupTool =
        name -> {
          if (deferredToolsError != null) {
            throw deferredToolsError;
          }
          return toolsByName.get(name);
        };
    JsonArray messages = hasValue(messagesEl) ? messagesEl.getAsJsonArray() : new JsonArray();
    JsonArray built = buildMessages(body.get("system"), messages, lookupTool);

    JsonObject parameters = new JsonObject();
    parameters.addProperty("max_tokens", maxTokens);
    if (temperature != null) {
      parameters.addProperty("temperature", temperature);
    }
    if (topP != null) {
      parameters.addProperty("top_p", topP);
    }
    if (topK != null) {
      if (topK < 0) {
        throw new ValidationException(
            "Parameter top_k must be a non-negative integer, got " + topK);
      }
      parameters.addProperty("top_k", topK);
    }
    JsonElement stopSequences = body.get("stop_sequences");
    if (hasValue(stopSequences)) {
      if (!stopSequences.isJsonArray()) {
        throw new ValidationException("Request body format invalid");
      }
      JsonArray stop = new JsonArray();
      for (JsonElement item : stopSequences.getAsJsonArray()) {
        if (!item.isJsonPrimitive() || !item.getAsJsonPrimitive().isString()) {
          throw new ValidationException("Request body format invalid");
        }
        stop.add(item.getAsString());
      }
      if (stop.size() > 0) {
        parameters.add("stop", stop);
      }
    }

    if (toolsError != null) {
      throw toolsError;
    }
    if (tools != null) {
      parameters.add("tools", tools);
    }
    JsonElement toolChoice = translateToolChoice(body.get("tool_choice"));
    if (toolChoice != null) {
      validateToolChoiceName(body.get("tool_choice"), body.get("tools"));
      parameters.add("tool_choice", toolChoice);
    }
    boolean toolChoiceNone = isToolChoiceNone(toolChoice);

    if (outputConfig != null) {
      JsonObject responseFormat = convertOutputConfigToResponseFormat(outputConfig);
      if (responseFormat != null) {
        parameters.add("response_format", responseFormat);
      }
      String effort = stringOrNull(outputConfig.get("effort"));
      if (effort != null && !effort.isEmpty()) {
        parameters.addProperty("reasoning_effort", effort);
      }
    }

    applyThinking(body.get("thinking"), parameters);

    parameters.addProperty("stream", stream);

    JsonObject input = new JsonObject();
    input.add("messages", built);
    JsonObject envelope = new JsonObject();
    envelope.addProperty("model", model);
    envelope.add("input", input);
    envelope.add("parameters", parameters);
    return new Parsed(envelope, model, toolChoiceNone);
  }

  private static void validateRequestFields(JsonObject body) {
    for (String field : body.keySet()) {
      if (SUPPORTED_FIELDS.contains(field)) {
        continue;
      }
      if (PLATFORM_FIELDS.contains(field)) {
        if ("container".equals(field)
            && hasValue(body.get(field))
            && stringOrNull(body.get(field)) == null) {
          throw new ValidationException(
              "CMaaS does not support container configuration objects. Only string IDs and null"
                  + " are accepted and ignored.");
        }
        LOG.debug("ignoring Anthropic platform field field={}", field);
        continue;
      }
      if ("cache_control".equals(field)) {
        throw new ValidationException("unsupported messages field \"" + field + "\"");
      }
      throw new ValidationException("unknown messages field \"" + field + "\"");
    }
  }

  /** Go: validateOutputConfig — effort / format.type checks. */
  private static void validateOutputConfig(JsonObject cfg) {
    if (cfg == null) {
      return;
    }
    String effort = stringOrNull(cfg.get("effort"));
    if (hasValue(cfg.get("effort")) && effort == null) {
      throw new ValidationException("invalid output_config.effort must be a string");
    }
    switch (effort == null ? "" : effort) {
      case "":
      case "low":
      case "medium":
      case "high":
      case "xhigh":
      case "max":
        break;
      default:
        throw new ValidationException(
            "invalid output_config.effort must be one of low, medium, high, xhigh, or max, got \""
                + effort
                + "\"");
    }
    JsonElement formatEl = cfg.get("format");
    if (!hasValue(formatEl)) {
      return;
    }
    if (!formatEl.isJsonObject()) {
      throw new ValidationException("Request body format invalid");
    }
    JsonObject format = formatEl.getAsJsonObject();
    String type = stringOrNull(format.get("type"));
    if (hasValue(format.get("type")) && type == null) {
      throw new ValidationException("Request body format invalid");
    }
    if (type == null || type.isEmpty()) {
      throw new ValidationException("output_config.format.type is required");
    }
    if (!"text".equals(type) && !"json_object".equals(type) && !"json_schema".equals(type)) {
      throw new ValidationException(
          "unsupported output_config.format.type \""
              + type
              + "\" (must be text, json_object, or json_schema)");
    }
  }

  /** Go: convertOutputConfigToResponseFormat. */
  private static JsonObject convertOutputConfigToResponseFormat(JsonObject cfg) {
    JsonObject format = objectValue(cfg.get("format"));
    if (format == null) {
      return null;
    }
    String type = stringOrNull(format.get("type"));
    if ("text".equals(type)) {
      return null;
    }
    if ("json_object".equals(type)) {
      JsonObject rf = new JsonObject();
      rf.addProperty("type", "json_object");
      return rf;
    }
    if ("json_schema".equals(type)) {
      JsonElement schema = format.get("schema");
      if (!hasValue(schema)) {
        throw new ValidationException(
            "output_config.format.schema is required when type is json_schema");
      }
      String name = "output";
      if (schema.isJsonObject()) {
        String title = stringOrNull(schema.getAsJsonObject().get("title"));
        if (title != null && !title.isEmpty()) {
          name = title;
        }
      }
      JsonObject jsonSchema = new JsonObject();
      jsonSchema.addProperty("name", name);
      jsonSchema.add("schema", schema.deepCopy());
      jsonSchema.addProperty("strict", false);
      JsonObject rf = new JsonObject();
      rf.addProperty("type", "json_schema");
      rf.add("json_schema", jsonSchema);
      return rf;
    }
    throw new ValidationException(
        "unsupported output_config.format.type \""
            + type
            + "\" (must be text, json_object, or json_schema)");
  }

  /** Go: applyMessageParameters' thinking switch, including the legacy adaptive+budget rule. */
  private static void applyThinking(JsonElement thinkingEl, JsonObject parameters) {
    if (!hasValue(thinkingEl)) {
      return;
    }
    if (!thinkingEl.isJsonObject()) {
      throw new ValidationException("Request body format invalid");
    }
    JsonObject thinking = thinkingEl.getAsJsonObject();
    String type = stringOrNull(thinking.get("type"));
    Long budget = longOrNull(thinking.get("budget_tokens"));
    if (hasValue(thinking.get("budget_tokens")) && budget == null) {
      throw new ValidationException("Request body format invalid");
    }

    boolean legacyAdaptiveBudget = "adaptive".equals(type) && budget != null;
    if (legacyAdaptiveBudget) {
      type = "enabled";
    }

    JsonObject kwargs = new JsonObject();
    switch (type == null ? "" : type) {
      case "enabled":
        if (budget == null) {
          throw new ValidationException(
              "thinking.budget_tokens is required when thinking.type is \"enabled\"");
        }
        if (budget <= 0) {
          throw new ValidationException(
              "thinking.budget_tokens must be a positive integer when thinking.type is"
                  + " \"enabled\", got "
                  + budget);
        }
        if (budget < 1024 && !legacyAdaptiveBudget) {
          throw new ValidationException(
              "thinking.budget_tokens must be at least 1024 when thinking.type is \"enabled\","
                  + " got "
                  + budget);
        }
        kwargs.addProperty("thinking", true);
        kwargs.addProperty("enable_thinking", true);
        parameters.addProperty("thinking_token_budget", budget);
        break;
      case "adaptive":
        kwargs.addProperty("thinking", true);
        kwargs.addProperty("enable_thinking", true);
        break;
      case "disabled":
        if (budget != null) {
          throw new ValidationException(
              "thinking.budget_tokens is not allowed when thinking.type is \"disabled\"");
        }
        kwargs.addProperty("thinking", false);
        kwargs.addProperty("enable_thinking", false);
        break;
      default:
        throw new ValidationException(
            "thinking.type must be in (enabled, adaptive, disabled), got \"" + type + "\"");
    }
    parameters.add("chat_template_kwargs", kwargs);
  }

  /** Go: translateAnthropicTools — {name, description, input_schema} to OpenAI function tools. */
  private static JsonArray translateTools(JsonElement toolsEl) {
    if (!hasValue(toolsEl)) {
      return null;
    }
    if (!toolsEl.isJsonArray()) {
      throw new ValidationException(
          "tools must be an array of {name, description, input_schema} objects");
    }
    JsonArray source = toolsEl.getAsJsonArray();
    JsonArray out = new JsonArray();
    for (int i = 0; i < source.size(); i++) {
      JsonElement item = source.get(i);
      if (!item.isJsonObject()) {
        throw new ValidationException(
            "tools must be an array of {name, description, input_schema} objects");
      }
      JsonObject tool = item.getAsJsonObject();
      String name = stringOrNull(tool.get("name"));
      if (name == null || name.isEmpty()) {
        if ((!hasValue(tool.get("name")) || name != null)
            && "mcp_toolset".equals(stringOrNull(tool.get("type")))) {
          continue;
        }
        throw new ValidationException("tools[" + i + "] missing name");
      }
      JsonElement schema = tool.get("input_schema");
      JsonObject parameters;
      if (!hasValue(schema) || (schema.isJsonObject() && schema.getAsJsonObject().size() == 0)) {
        // An explicit empty input_schema is normalized to an equivalent non-empty object schema.
        parameters = new JsonObject();
        parameters.addProperty("type", "object");
        parameters.add("properties", new JsonObject());
      } else {
        if (!schema.isJsonObject()) {
          throw new ValidationException(
              "tools must be an array of {name, description, input_schema} objects");
        }
        parameters = schema.getAsJsonObject();
      }
      JsonObject function = new JsonObject();
      function.addProperty("name", name);
      String description = stringOrNull(tool.get("description"));
      if (description != null && !description.isEmpty()) {
        function.addProperty("description", description);
      }
      function.add("parameters", parameters.deepCopy());
      JsonObject outTool = new JsonObject();
      outTool.addProperty("type", "function");
      outTool.add("function", function);
      out.add(outTool);
    }
    return out;
  }

  /** Go: translateAnthropicToolChoice — auto/any/none strings, or the object forms. */
  private static JsonElement translateToolChoice(JsonElement choice) {
    if (!hasValue(choice)) {
      return null;
    }
    if (choice.isJsonPrimitive() && choice.getAsJsonPrimitive().isString()) {
      String value = choice.getAsString();
      switch (value) {
        case "auto":
        case "none":
          return choice.deepCopy();
        case "any":
          return JsonParser.parseString("\"required\"");
        default:
          throw new ValidationException("tool_choice string must be one of: auto, any, none");
      }
    }
    if (!choice.isJsonObject()) {
      throw new ValidationException("tool_choice must be a string or object");
    }
    JsonObject obj = choice.getAsJsonObject();
    String type = stringOrNull(obj.get("type"));
    if (type == null) {
      throw new ValidationException("tool_choice must be a string or object");
    }
    switch (type) {
      case "auto":
      case "none":
        return new com.google.gson.JsonPrimitive(type);
      case "any":
        return new com.google.gson.JsonPrimitive("required");
      case "tool":
        String name = stringOrNull(obj.get("name"));
        if (name == null || name.isEmpty()) {
          throw new ValidationException("tool_choice type=tool requires name");
        }
        JsonObject fn = new JsonObject();
        fn.addProperty("name", name);
        JsonObject out = new JsonObject();
        out.addProperty("type", "function");
        out.add("function", fn);
        return out;
      default:
        throw new ValidationException("tool_choice type \"" + type + "\" is not supported");
    }
  }

  /** Go: validateToolChoiceName — a named tool_choice must exist in the tools list. */
  private static void validateToolChoiceName(JsonElement toolChoice, JsonElement tools) {
    if (!hasValue(toolChoice)
        || !toolChoice.isJsonObject()
        || !hasValue(tools)
        || !tools.isJsonArray()) {
      return;
    }
    JsonObject obj = toolChoice.getAsJsonObject();
    if (!"tool".equals(stringOrNull(obj.get("type")))) {
      return;
    }
    String name = stringOrNull(obj.get("name"));
    if (name == null || name.isEmpty()) {
      return;
    }
    for (JsonElement item : tools.getAsJsonArray()) {
      if (item.isJsonObject() && name.equals(stringOrNull(item.getAsJsonObject().get("name")))) {
        return;
      }
    }
    throw new ValidationException(
        "tool_choice references tool \"" + name + "\" which is not in the tools list");
  }

  private static boolean isToolChoiceNone(JsonElement toolChoice) {
    return toolChoice != null
        && toolChoice.isJsonPrimitive()
        && toolChoice.getAsJsonPrimitive().isString()
        && "none".equals(toolChoice.getAsString());
  }

  // ==================================================================
  // Messages conversion (Go: buildSDKMessages + parseContentBlocks)
  // ==================================================================

  /**
   * Converts the Anthropic system field plus messages array into flat OpenAI-shaped messages. All
   * system text merges into a single leading system message; tool_result blocks expand into
   * dedicated tool messages, flushing any pending text/tool_use content first.
   */
  private static JsonArray buildMessages(
      JsonElement system, JsonArray messages, Function<String, JsonObject> lookupTool) {
    JsonArray out = new JsonArray();

    List<String> systemParts = new ArrayList<>();
    if (hasValue(system)) {
      systemParts.add(extractText(system, "system"));
    }
    for (int i = 0; i < messages.size(); i++) {
      JsonObject message = messageAt(messages, i);
      if (!"system".equals(stringOrNull(message.get("role")))) {
        continue;
      }
      List<ContentBlock> blocks =
          parseContentBlocks(message.get("content"), "messages[" + i + "].content", "system", null);
      for (int j = 0; j < blocks.size(); j++) {
        ContentBlock block = blocks.get(j);
        if (!"text".equals(block.type)) {
          throw new ValidationException(
              "messages["
                  + i
                  + "].content["
                  + j
                  + "] type \""
                  + block.type
                  + "\" is not supported in system messages (only text blocks are supported)");
        }
        systemParts.add(block.text);
      }
    }
    if (!systemParts.isEmpty()) {
      JsonObject systemMessage = new JsonObject();
      systemMessage.addProperty("role", "system");
      systemMessage.addProperty("content", String.join("\n\n", systemParts));
      out.add(systemMessage);
    }

    if (messages.size() == 0 && systemParts.isEmpty()) {
      throw new ValidationException("[] is too short for messages");
    }
    if (messages.size() == 0) {
      // System prompt present but no turns: give the backend one empty user turn to answer.
      JsonObject empty = new JsonObject();
      empty.addProperty("role", "user");
      empty.addProperty("content", "");
      out.add(empty);
      return out;
    }

    for (int i = 0; i < messages.size(); i++) {
      JsonObject message = messageAt(messages, i);
      String role = stringOrNull(message.get("role"));
      if ("system".equals(role)) {
        continue;
      }
      if (!"user".equals(role) && !"assistant".equals(role)) {
        if (role == null) {
          throw new ValidationException("Request body format invalid");
        }
        throw new ValidationException(
            "messages["
                + i
                + "].role must be one of ['user', 'assistant', 'system'], got \""
                + role
                + "\"");
      }
      List<ContentBlock> blocks =
          parseContentBlocks(
              message.get("content"), "messages[" + i + "].content", role, lookupTool);

      JsonArray pendingParts = new JsonArray();
      JsonArray pendingToolCalls = null;
      StringBuilder reasoning = new StringBuilder();
      boolean pendingSeen = false;

      for (int j = 0; j < blocks.size(); j++) {
        ContentBlock block = blocks.get(j);
        switch (block.type) {
          case "text":
          case "document":
            pendingParts.add(textPart(block.text));
            pendingSeen = true;
            break;
          case "thinking":
            reasoning.append(block.text);
            pendingSeen = true;
            break;
          case "image":
            pendingParts.add(imagePart(block.imageUrl));
            pendingSeen = true;
            break;
          case "tool_use":
            if (!"assistant".equals(role)) {
              throw new ValidationException(
                  "messages["
                      + i
                      + "].content["
                      + j
                      + "] tool_use is only valid in assistant messages");
            }
            if (pendingToolCalls == null) {
              pendingToolCalls = new JsonArray();
            }
            JsonObject fn = new JsonObject();
            fn.addProperty("name", block.toolName);
            fn.addProperty(
                "arguments", block.toolInput == null ? "{}" : block.toolInput.toString());
            JsonObject call = new JsonObject();
            call.addProperty("id", block.toolId);
            call.addProperty("type", "function");
            call.add("function", fn);
            pendingToolCalls.add(call);
            pendingSeen = true;
            break;
          case "tool_result":
            if (pendingSeen) {
              out.add(buildMessage(role, contentFromParts(pendingParts), pendingToolCalls, ""));
              pendingParts = new JsonArray();
              pendingToolCalls = null;
              pendingSeen = false;
            }
            JsonObject toolMessage = new JsonObject();
            toolMessage.addProperty("role", "tool");
            toolMessage.addProperty("tool_call_id", block.toolUseId);
            toolMessage.add("content", block.resultContent);
            out.add(toolMessage);
            break;
          default:
            break;
        }
      }
      if (pendingSeen) {
        out.add(
            buildMessage(
                role, contentFromParts(pendingParts), pendingToolCalls, reasoning.toString()));
      }
      if (blocks.isEmpty()) {
        // Preserve an explicitly empty Anthropic message.
        out.add(buildMessage(role, new JsonPrimitive(""), null, ""));
      }
    }
    return out;
  }

  private static JsonObject buildMessage(
      String role, JsonElement content, JsonArray toolCalls, String reasoning) {
    JsonObject message = new JsonObject();
    message.addProperty("role", role);
    message.add("content", content);
    if (!reasoning.isEmpty()) {
      message.addProperty("reasoning_content", reasoning);
    }
    if (toolCalls != null && toolCalls.size() > 0) {
      message.add("tool_calls", toolCalls);
    }
    return message;
  }

  private static JsonObject messageAt(JsonArray messages, int index) {
    JsonElement element = messages.get(index);
    if (!element.isJsonObject()) {
      throw new ValidationException("Request body format invalid");
    }
    return element.getAsJsonObject();
  }

  /** Typed view of an Anthropic content block (Go: parsedContentBlock). */
  private static final class ContentBlock {
    String type;
    String text;
    String toolId;
    String toolName;
    JsonElement toolInput;
    String toolUseId;
    JsonElement resultContent;
    String imageUrl;
  }

  /** Normalizes a string or block array; only assistant thinking is replayed. */
  private static List<ContentBlock> parseContentBlocks(
      JsonElement content, String where, String role, Function<String, JsonObject> lookupTool) {
    List<ContentBlock> out = new ArrayList<>();
    if (content == null || content.isJsonNull()) {
      return out;
    }
    if (content.isJsonPrimitive() && content.getAsJsonPrimitive().isString()) {
      ContentBlock block = new ContentBlock();
      block.type = "text";
      block.text = content.getAsString();
      out.add(block);
      return out;
    }
    if (!content.isJsonArray()) {
      throw new ValidationException(where + " must be a string or an array of content blocks");
    }
    JsonArray array = content.getAsJsonArray();
    for (int j = 0; j < array.size(); j++) {
      JsonElement element = array.get(j);
      if (!element.isJsonObject()) {
        throw new ValidationException(where + " must be a string or an array of content blocks");
      }
      JsonObject raw = element.getAsJsonObject();
      String type = stringOrNull(raw.get("type"));
      if (type == null) {
        throw new ValidationException(where + "[" + j + "] missing block type");
      }
      switch (type) {
        case "text":
          {
            String text = stringOrNull(raw.get("text"));
            if (text == null) {
              throw new ValidationException(where + "[" + j + "] missing text field");
            }
            ContentBlock block = new ContentBlock();
            block.type = "text";
            block.text = text;
            out.add(block);
            break;
          }
        case "image":
          {
            ContentBlock block = new ContentBlock();
            block.type = "image";
            block.imageUrl = parseImageSource(raw.get("source"), where + "[" + j + "].source");
            out.add(block);
            break;
          }
        case "tool_use":
          {
            String id = stringOrNull(raw.get("id"));
            if (id == null) {
              throw new ValidationException(where + "[" + j + "] tool_use missing id");
            }
            String name = stringOrNull(raw.get("name"));
            if (name == null) {
              throw new ValidationException(where + "[" + j + "] tool_use missing name");
            }
            if (name.trim().isEmpty()) {
              throw new ValidationException(
                  where + "[" + j + "] tool_use name must be a non-empty string");
            }
            ContentBlock block = new ContentBlock();
            block.type = "tool_use";
            block.toolId = id;
            block.toolName = name;
            JsonElement input = raw.get("input");
            block.toolInput = hasValue(input) ? input : new JsonObject();
            out.add(block);
            break;
          }
        case "tool_result":
          {
            if (!"user".equals(role)) {
              throw new ValidationException(
                  where + "[" + j + "] tool_result is only valid in user messages");
            }
            String toolUseId = stringOrNull(raw.get("tool_use_id"));
            if (toolUseId == null) {
              throw new ValidationException(where + "[" + j + "] tool_result missing tool_use_id");
            }
            ContentBlock block = new ContentBlock();
            block.type = "tool_result";
            block.toolUseId = toolUseId;
            block.resultContent =
                extractToolResultContent(
                    raw.get("content"), where + "[" + j + "].content", lookupTool);
            out.add(block);
            break;
          }
        case "document":
          {
            ContentBlock block = new ContentBlock();
            block.type = "document";
            block.text = extractDocumentText(raw, where + "[" + j + "]");
            out.add(block);
            break;
          }
        case "tool_reference":
          throw new ValidationException(
              where
                  + "["
                  + j
                  + "] type \"tool_reference\" is not supported here; place it inside"
                  + " tool_result.content");
        case "thinking":
          {
            String thinking = stringOrNull(raw.get("thinking"));
            if ("assistant".equals(role) && thinking != null && !thinking.isEmpty()) {
              ContentBlock block = new ContentBlock();
              block.type = "thinking";
              block.text = thinking;
              out.add(block);
            }
            break;
          }
        default:
          throw new ValidationException(
              where + "[" + j + "] type \"" + type + "\" is not supported");
      }
    }
    return out;
  }

  /** Go: extractText — system-style content, string or array of text blocks only. */
  private static String extractText(JsonElement content, String where) {
    if (content.isJsonPrimitive() && content.getAsJsonPrimitive().isString()) {
      return content.getAsString();
    }
    List<ContentBlock> blocks = parseContentBlocks(content, where, "system", null);
    StringBuilder text = new StringBuilder();
    for (int j = 0; j < blocks.size(); j++) {
      ContentBlock block = blocks.get(j);
      if (!"text".equals(block.type)) {
        throw new ValidationException(
            where
                + "["
                + j
                + "] type \""
                + block.type
                + "\" is not supported here (only text blocks are supported)");
      }
      text.append(block.text);
    }
    return text.toString();
  }

  private static String parseImageSource(JsonElement source, String where) {
    if (source == null || !source.isJsonObject()) {
      throw new ValidationException(where + " must be an image source object");
    }
    JsonObject object = source.getAsJsonObject();
    if (!"base64".equals(stringOrNull(object.get("type")))) {
      throw new ValidationException(
          where + ".type must be base64; URL and file sources are not supported");
    }
    String media = stringOrNull(object.get("media_type"));
    String data = stringOrNull(object.get("data"));
    try {
      return ImageInput.normalizeImageUrl(
          "data:" + (media == null ? "" : media) + ";base64," + (data == null ? "" : data));
    } catch (RuntimeException e) {
      throw new ValidationException(where + ": " + CmaasErrors.message(e));
    }
  }

  private static JsonObject textPart(String text) {
    JsonObject part = new JsonObject();
    part.addProperty("type", "text");
    part.addProperty("text", text);
    return part;
  }

  private static JsonObject imagePart(String url) {
    JsonObject part = new JsonObject();
    part.addProperty("type", "image_url");
    JsonObject image = new JsonObject();
    image.addProperty("url", url);
    part.add("image_url", image);
    return part;
  }

  private static JsonElement contentFromParts(JsonArray parts) {
    StringBuilder text = new StringBuilder();
    for (JsonElement part : parts) {
      if (!"text".equals(stringOrNull(part.getAsJsonObject().get("type")))) {
        return parts;
      }
      text.append(part.getAsJsonObject().get("text").getAsString());
    }
    return new com.google.gson.JsonPrimitive(text.toString());
  }

  private static JsonElement extractToolResultContent(
      JsonElement content, String where, Function<String, JsonObject> lookupTool) {
    return contentFromParts(parseInputParts(content, where, true, lookupTool));
  }

  private static JsonArray parseInputParts(
      JsonElement content, String where, boolean images, Function<String, JsonObject> lookupTool) {
    JsonArray parts = new JsonArray();
    if (!hasValue(content)) return parts;
    if (content.isJsonPrimitive() && content.getAsJsonPrimitive().isString()) {
      parts.add(textPart(content.getAsString()));
      return parts;
    }
    if (!content.isJsonArray()) {
      throw new ValidationException(where + " must be a string or an array of content blocks");
    }
    for (int i = 0; i < content.getAsJsonArray().size(); i++) {
      JsonElement element = content.getAsJsonArray().get(i);
      if (!element.isJsonObject())
        throw new ValidationException(where + " must contain content blocks");
      JsonObject block = element.getAsJsonObject();
      String type = stringOrNull(block.get("type"));
      if ("text".equals(type)) {
        String text = stringOrNull(block.get("text"));
        if (text == null) throw new ValidationException(where + "[" + i + "] missing text field");
        parts.add(textPart(text));
      } else if (images && "image".equals(type)) {
        parts.add(imagePart(parseImageSource(block.get("source"), where + "[" + i + "].source")));
      } else if (images && "document".equals(type)) {
        JsonObject source = objectValue(block.get("source"));
        String text = source == null ? null : stringOrNull(source.get("data"));
        if (source == null
            || !"text".equals(stringOrNull(source.get("type")))
            || !"text/plain".equals(stringOrNull(source.get("media_type")))
            || text == null) {
          throw new ValidationException(
              where
                  + "["
                  + i
                  + "].source must be a text/plain document with type text and string data");
        }
        parts.add(textPart(documentTextWithTitle(block, text)));
      } else if (images && "search_result".equals(type)) {
        JsonObject result = new JsonObject();
        for (String field : new String[] {"source", "title", "content"}) {
          if (block.has(field)) {
            result.add(field, block.get(field).deepCopy());
          }
        }
        parts.add(textPart("\n" + result + "\n"));
      } else if (images && "tool_reference".equals(type)) {
        if (lookupTool == null) {
          throw new ValidationException(
              where + "[" + i + "] type \"tool_reference\" is not supported here");
        }
        String name = stringOrNull(block.get("tool_name"));
        if (name == null || name.trim().isEmpty()) {
          throw new ValidationException(where + "[" + i + "].tool_name must be a non-empty string");
        }
        JsonObject definition = lookupTool.apply(name);
        if (definition == null) {
          throw new ValidationException(
              where + "[" + i + "].tool_name \"" + name + "\" has no matching definition in tools");
        }
        parts.add(textPart("\n" + definition + "\n"));
      } else {
        throw new ValidationException(
            where
                + "["
                + i
                + "] type \""
                + type
                + "\" is not supported"
                + (images
                    ? " in tool_result.content"
                    : "; document.source.content supports only text blocks"));
      }
    }
    return parts;
  }

  /**
   * Go: extractDocumentText — plain-text and content-block sources only; PDF/base64/url sources are
   * rejected because the proxy cannot extract their text. An optional title prefixes a light
   * heading.
   */
  private static String extractDocumentText(JsonObject block, String where) {
    JsonElement source = block.get("source");
    if (!hasValue(source)) {
      throw new ValidationException(where + " document missing source");
    }
    if (!source.isJsonObject()) {
      throw new ValidationException(where + " document.source must be an object");
    }
    JsonObject src = source.getAsJsonObject();
    String srcType = stringOrNull(src.get("type"));
    if (srcType == null) {
      throw new ValidationException(where + " document.source missing type");
    }
    String text;
    switch (srcType) {
      case "text":
        String mediaType = stringOrNull(src.get("media_type"));
        if (mediaType != null && !mediaType.isEmpty() && !"text/plain".equals(mediaType)) {
          throw new ValidationException(
              where
                  + " document.source media_type \""
                  + mediaType
                  + "\" is not supported (only text/plain)");
        }
        text = stringOrNull(src.get("data"));
        if (text == null) {
          throw new ValidationException(where + " document.source.text missing data field");
        }
        break;
      case "content":
        text =
            contentFromParts(
                    parseInputParts(
                        src.get("content"), where + ".document.source.content", false, null))
                .getAsString();
        break;
      case "base64":
      case "url":
        throw new ValidationException(
            where
                + " document.source type \""
                + srcType
                + "\" is not supported (PDF documents require text extraction unavailable in the"
                + " proxy)");
      default:
        throw new ValidationException(
            where + " document.source type \"" + srcType + "\" is not supported");
    }
    return documentTextWithTitle(block, text);
  }

  private static String documentTextWithTitle(JsonObject block, String text) {
    String title = stringOrNull(block.get("title"));
    if (title == null || title.isEmpty()) {
      return text;
    }
    return "Document: " + title + "\n\n" + text;
  }

  // ==================================================================
  // Response side (Go: writeResponse)
  // ==================================================================

  /** Rebuilds the decrypted gateway envelope as an Anthropic Messages response. */
  static JsonObject toMessage(JsonObject envelope, String model, boolean toolChoiceNone) {
    JsonObject output = envelope.getAsJsonObject("output");
    JsonObject choice = firstChoice(output);
    JsonObject message = choice == null ? null : choice.getAsJsonObject("message");

    String content = message == null ? null : stringOrNull(message.get("content"));
    String reasoning = null;
    if (message != null) {
      reasoning = stringOrNull(message.get("reasoning_content"));
      if (reasoning == null || reasoning.isEmpty()) {
        reasoning = stringOrNull(message.get("reasoning"));
      }
    }
    List<JsonObject> toolCalls = new ArrayList<>();
    if (!toolChoiceNone && message != null && hasValue(message.get("tool_calls"))) {
      for (JsonElement element : message.getAsJsonArray("tool_calls")) {
        JsonObject toolUse = toToolUseBlock(element);
        if (toolUse != null) {
          toolCalls.add(toolUse);
        }
      }
    }

    JsonArray contentBlocks = new JsonArray();
    if (reasoning != null && !reasoning.isEmpty()) {
      JsonObject thinking = new JsonObject();
      thinking.addProperty("type", "thinking");
      thinking.addProperty("thinking", reasoning);
      // CMaaS reasoning is plaintext; the backend does not supply Anthropic signatures.
      thinking.addProperty("signature", "");
      contentBlocks.add(thinking);
    }
    if (content != null && !content.isEmpty()) {
      JsonObject text = new JsonObject();
      text.addProperty("type", "text");
      text.addProperty("text", content);
      contentBlocks.add(text);
    }
    for (JsonObject toolUse : toolCalls) {
      contentBlocks.add(toolUse);
    }
    if (contentBlocks.size() == 0) {
      JsonObject text = new JsonObject();
      text.addProperty("type", "text");
      text.addProperty("text", "");
      contentBlocks.add(text);
    }

    String finishReason = choice == null ? null : stringOrNull(choice.get("finish_reason"));
    String stopReason = mapStopReason(finishReason, !toolCalls.isEmpty());
    String stopSequence = matchedStopSequence(choice == null ? null : choice.get("matched_stop"));
    if ("stop".equals(finishReason) && toolCalls.isEmpty() && stopSequence != null) {
      stopReason = "stop_sequence";
    }

    String requestId = requestIdOr(envelope);
    JsonObject response = new JsonObject();
    response.addProperty("id", "msg_" + requestId);
    response.addProperty("type", "message");
    response.addProperty("role", "assistant");
    response.add("content", contentBlocks);
    response.addProperty("model", model);
    response.addProperty("stop_reason", stopReason);
    response.addProperty("stop_sequence", stopSequence);
    response.add("usage", mapUsage(envelope.get("usage")));
    return response;
  }

  /** Go: anthropicToolUseBlock — OpenAI tool_calls[] entry to Anthropic tool_use content block. */
  private static JsonObject toToolUseBlock(JsonElement element) {
    if (!element.isJsonObject()) {
      return null;
    }
    JsonObject call = element.getAsJsonObject();
    JsonObject function = call.getAsJsonObject("function");
    String name = function == null ? null : stringOrNull(function.get("name"));
    String arguments = function == null ? null : stringOrNull(function.get("arguments"));
    String id = stringOrNull(call.get("id"));
    if (id == null || id.isEmpty()) {
      id = "toolu_" + UUID.randomUUID();
    }
    JsonObject input = new JsonObject();
    if (arguments != null && !arguments.isEmpty()) {
      try {
        JsonElement parsed = JsonParser.parseString(arguments);
        if (parsed.isJsonObject()) {
          input = parsed.getAsJsonObject();
        }
      } catch (RuntimeException e) {
        LOG.warn(
            "tool_call {} arguments are not valid JSON, surfacing empty input: {}",
            id,
            e.getMessage());
      }
    }
    JsonObject block = new JsonObject();
    block.addProperty("type", "tool_use");
    block.addProperty("id", id);
    block.addProperty("name", name == null ? "" : name);
    block.add("input", input);
    return block;
  }

  /** Go: mapStopReason — stop/length/tool_calls → end_turn/max_tokens/tool_use. */
  private static String mapStopReason(String finishReason, boolean hasToolCalls) {
    if ("length".equals(finishReason)) {
      return "max_tokens";
    }
    if ("tool_calls".equals(finishReason) || "function_call".equals(finishReason)) {
      return "tool_use";
    }
    return hasToolCalls ? "tool_use" : "end_turn";
  }

  /** Go: matchedStopSequence — only string-valued matched_stop surfaces as stop_sequence. */
  private static String matchedStopSequence(JsonElement matchedStop) {
    if (!hasValue(matchedStop)
        || !matchedStop.isJsonPrimitive()
        || !matchedStop.getAsJsonPrimitive().isString()) {
      return null;
    }
    return matchedStop.getAsString();
  }

  /**
   * Go: mapAnthropicUsage — OpenAI-style prompt tokens include cached tokens, while Anthropic
   * reports cache reads separately. The backend does not expose cache-creation tokens.
   */
  private static JsonObject mapUsage(JsonElement usage) {
    long input = 0;
    long output = 0;
    long cached = 0;
    if (usage != null && usage.isJsonObject()) {
      JsonObject src = usage.getAsJsonObject();
      input = longValue(src.get("input_tokens"));
      output = longValue(src.get("output_tokens"));
      JsonObject details = src.getAsJsonObject("prompt_tokens_details");
      if (details != null) {
        cached = longValue(details.get("cached_tokens"));
      }
    }
    if (cached < 0) {
      cached = 0;
    }
    long inputTokens = input - cached;
    if (inputTokens < 0) {
      inputTokens = 0;
    }
    JsonObject out = new JsonObject();
    out.addProperty("input_tokens", inputTokens);
    out.addProperty("output_tokens", output);
    out.addProperty("cache_read_input_tokens", cached);
    out.addProperty("cache_creation_input_tokens", 0);
    return out;
  }

  // ==================================================================
  // Streaming (Go: writeStream) — envelope chunk JSON -> Anthropic SSE frames
  // ==================================================================

  /**
   * Wraps a Flowable of decrypted envelope chunk frames as Anthropic SSE frames. Each emitted
   * element is a complete {@code event: <name>\ndata: <json>\n\n} frame ready for the wire.
   * Mid-stream errors surface as a terminal Anthropic {@code error} event followed by completion.
   */
  static Flowable<String> toEventStream(
      Flowable<String> chunks, String model, boolean toolChoiceNone) {
    return toEventStream(chunks, model, toolChoiceNone, error -> {});
  }

  /** Lets the HTTP pull adapter stop reading when a terminal error is emitted in-band. */
  static Flowable<String> toEventStream(
      Flowable<String> chunks,
      String model,
      boolean toolChoiceNone,
      Consumer<Throwable> onSseError) {
    return Flowable.create(
        emitter -> {
          StreamTranslator translator =
              new StreamTranslator(model, toolChoiceNone, emitter, onSseError);
          // message_start is held back until the first upstream signal: a stream-open failure must
          // reach the subscriber as onError (so HTTP adapters can answer with an error envelope
          // instead of a half-open SSE stream), mirroring the Go proxy's preflight behavior. Once
          // any content has flowed, later failures become a terminal in-stream error event.
          boolean[] started = {false};
          Runnable startOnce =
              () -> {
                if (!started[0] && !emitter.isCancelled()) {
                  started[0] = true;
                  translator.start();
                }
              };
          // Bind downstream cancellation to the upstream HTTP stream BEFORE subscribing. The chunks
          // source runs its blocking read inside subscribe() (on the subscribing thread), so the
          // lambda form {@code Disposable d = chunks.subscribe(...)} would only return — and only
          // then reach setCancellable — after the whole stream was consumed, leaving downstream
          // cancellation (e.g. take(1)) unable to reach the upstream reader. A custom Subscriber
          // captures the upstream Subscription in onSubscribe, which RxJava invokes synchronously
          // before the source starts emitting, so the cancel path (closing the HTTP stream and
          // dropping its open-stream registry entry) is wired up in time.
          chunks.subscribe(
              new org.reactivestreams.Subscriber<String>() {
                private org.reactivestreams.Subscription upstream;
                private boolean done;

                @Override
                public void onSubscribe(org.reactivestreams.Subscription s) {
                  upstream = s;
                  emitter.setCancellable(s::cancel);
                  s.request(Long.MAX_VALUE);
                }

                @Override
                public void onNext(String chunk) {
                  if (done || emitter.isCancelled()) {
                    return;
                  }
                  startOnce.run();
                  if (emitter.isCancelled()) {
                    return;
                  }
                  try {
                    translator.onChunk(chunk);
                  } catch (RuntimeException error) {
                    // A malformed upstream chunk must cancel the source and terminate with an
                    // SSE error, not throw out of Subscriber.onNext or leave the HTTP reader open.
                    // BUFFER may defer emitter cleanup until downstream requests the error frames.
                    // Cancel explicitly so a zero-demand subscriber cannot keep the reader open.
                    try {
                      onError(error);
                    } finally {
                      upstream.cancel();
                    }
                  }
                }

                @Override
                public void onError(Throwable error) {
                  if (done || emitter.isCancelled()) {
                    return;
                  }
                  done = true;
                  if (!started[0]) {
                    emitter.onError(error);
                    return;
                  }
                  translator.onError(error);
                  emitter.onComplete();
                }

                @Override
                public void onComplete() {
                  if (done || emitter.isCancelled()) {
                    return;
                  }
                  done = true;
                  startOnce.run();
                  translator.onComplete();
                  emitter.onComplete();
                }
              });
        },
        BackpressureStrategy.BUFFER);
  }

  /** A logical block in first-appearance order, independent of when it can be emitted. */
  private static final class StreamBlock {
    final String kind;
    final Deque<String> pending = new ArrayDeque<>();
    final StringBuilder arguments;
    int index = -1;
    boolean sealed;
    String id;
    String name;

    StreamBlock(String kind) {
      this.kind = kind;
      this.arguments = "tool_use".equals(kind) ? new StringBuilder() : null;
    }

    boolean isTool() {
      return arguments != null;
    }
  }

  /**
   * The upstream can interleave tools and text, but Anthropic consumers expect one open block at a
   * time. Only the head of the queue streams; a tool remains at the head until upstream completion
   * because individual tool deltas have no end marker.
   */
  private static final class StreamTranslator {
    private static final int MAX_BUFFERED_CHARS = 4 * 1024 * 1024;
    private static final int MAX_PENDING_BLOCKS = 4096;
    private static final int FRAGMENT_OVERHEAD = 32;

    private final String id;
    private final String model;
    private final boolean toolChoiceNone;
    private final FlowableEmitter<String> emitter;
    private final Consumer<Throwable> onSseError;
    private final Map<Integer, StreamBlock> toolsByIndex = new LinkedHashMap<>();
    private final Deque<StreamBlock> blocks = new ArrayDeque<>();

    private StreamBlock textBlock;
    private int bufferedChars;
    private int nextIndex = 0;

    private String finishReason;
    private JsonElement matchedStop;
    private JsonElement usage;
    private String lastRequestId;

    StreamTranslator(
        String model,
        boolean toolChoiceNone,
        FlowableEmitter<String> emitter,
        Consumer<Throwable> onSseError) {
      this.id = "msg_" + UUID.randomUUID();
      this.model = model;
      this.toolChoiceNone = toolChoiceNone;
      this.emitter = emitter;
      this.onSseError = onSseError;
    }

    void start() {
      JsonObject message = new JsonObject();
      message.addProperty("id", id);
      message.addProperty("type", "message");
      message.addProperty("role", "assistant");
      message.add("content", new JsonArray());
      message.addProperty("model", model);
      message.add("stop_reason", JsonNull.INSTANCE);
      message.add("stop_sequence", JsonNull.INSTANCE);
      message.add("usage", mapUsage(null));

      JsonObject event = new JsonObject();
      event.addProperty("type", "message_start");
      event.add("message", message);
      emit("message_start", event);
    }

    void onChunk(String frameJson) {
      JsonObject frame = JsonParser.parseString(frameJson).getAsJsonObject();
      String requestId = requestIdOr(frame);
      if (requestId != null) {
        lastRequestId = requestId;
      }
      // include_usage makes DashScope send a final usage-only frame whose choices list is empty;
      // capture usage before the choice-based early return below can drop that frame.
      if (hasValue(frame.get("usage"))) {
        usage = frame.get("usage");
      }
      JsonObject output = frame.getAsJsonObject("output");
      JsonObject choice = firstChoice(output);
      if (choice == null) {
        return;
      }
      if (hasValue(choice.get("finish_reason"))) {
        finishReason = stringOrNull(choice.get("finish_reason"));
        if (hasValue(choice.get("matched_stop"))) {
          matchedStop = choice.get("matched_stop");
        }
      }

      JsonObject delta = choice.getAsJsonObject("delta");
      if (delta == null) {
        return;
      }
      String reasoning = stringOrNull(delta.get("reasoning_content"));
      if (reasoning == null || reasoning.isEmpty()) {
        reasoning = stringOrNull(delta.get("reasoning"));
      }
      if (reasoning != null && !reasoning.isEmpty()) {
        writeText("thinking", reasoning);
      }
      String content = stringOrNull(delta.get("content"));
      if (content != null && !content.isEmpty()) {
        writeText("text", content);
      }
      JsonElement toolCalls = delta.get("tool_calls");
      if (!toolChoiceNone && hasValue(toolCalls) && toolCalls.isJsonArray()) {
        for (JsonElement element : toolCalls.getAsJsonArray()) {
          if (element.isJsonObject()) {
            writeToolDelta(element.getAsJsonObject());
          }
        }
      }
    }

    void onError(Throwable error) {
      // Do not stop the open block: a partial tool must not become executable.
      toolsByIndex.clear();
      blocks.clear();
      textBlock = null;
      String requestId = CmaasErrors.requestIdFrom(error);
      if (requestId == null || requestId.isEmpty()) {
        requestId = lastRequestId != null ? lastRequestId : UUID.randomUUID().toString();
      }
      JsonObject detail = new JsonObject();
      detail.addProperty("type", errorType(error));
      detail.addProperty("message", errorMessage(error));
      JsonObject event = new JsonObject();
      event.addProperty("type", "error");
      event.add("error", detail);
      event.addProperty("id", id);
      event.addProperty("request_id", requestId);
      onSseError.accept(error);
      emit("error", event);
    }

    void onComplete() {
      boolean maxTokens = "length".equals(finishReason);
      // Validate every tool before finalizing any of them. A token-limit termination has its own
      // stop reason and may contain deliberately incomplete arguments.
      for (Map.Entry<Integer, StreamBlock> tool : toolsByIndex.entrySet()) {
        StreamBlock block = tool.getValue();
        if (blank(block.name)) {
          onError(
              CmaasErrors.of(
                  "tool call at index " + tool.getKey() + " is missing a non-empty name"));
          return;
        }
        if (!maxTokens && !validToolArguments(block.arguments)) {
          onError(
              CmaasErrors.of(
                  "tool call at index " + tool.getKey() + " has invalid JSON object arguments"));
          return;
        }
        block.sealed = true;
      }
      sealTextBlock();
      drainBlocks();
      if (emitter.isCancelled()) {
        return;
      }
      boolean sawToolCall = !toolsByIndex.isEmpty();
      String stopReason = mapStopReason(finishReason, sawToolCall);
      String stopSequence = matchedStopSequence(matchedStop);
      if ("stop".equals(finishReason) && !sawToolCall && stopSequence != null) {
        stopReason = "stop_sequence";
      }
      JsonObject deltaObj = new JsonObject();
      deltaObj.addProperty("stop_reason", stopReason);
      deltaObj.addProperty("stop_sequence", stopSequence);
      JsonObject event = new JsonObject();
      event.addProperty("type", "message_delta");
      event.add("delta", deltaObj);
      event.add("usage", mapUsage(usage));
      emit("message_delta", event);

      JsonObject stop = new JsonObject();
      stop.addProperty("type", "message_stop");
      emit("message_stop", stop);
    }

    private void writeText(String kind, String text) {
      if (textBlock == null || !kind.equals(textBlock.kind)) {
        sealTextBlock();
        textBlock = enqueue(kind);
      }
      writeFragment(textBlock, text);
      drainBlocks();
    }

    private void sealTextBlock() {
      if (textBlock != null) {
        textBlock.sealed = true;
        textBlock = null;
      }
    }

    private void writeToolDelta(JsonObject call) {
      JsonObject function = call.getAsJsonObject("function");
      String name = function == null ? null : stringOrNull(function.get("name"));
      String arguments = function == null ? null : stringOrNull(function.get("arguments"));
      String id = stringOrNull(call.get("id"));
      if ((name == null || name.isEmpty())
          && (arguments == null || arguments.isEmpty())
          && blank(id)) {
        return; // Ignore empty backend fragments, not genuine tool metadata.
      }
      Long index = longOrNull(call.get("index"));
      if (index == null || index < 0 || index > Integer.MAX_VALUE) {
        throw CmaasErrors.of("tool call index must be a non-negative integer in range");
      }
      int toolIndex = index.intValue();
      StreamBlock block = toolsByIndex.get(toolIndex);
      if (block == null) {
        sealTextBlock();
        block = enqueue("tool_use");
        toolsByIndex.put(toolIndex, block);
      }
      // Keep backend metadata separately from the generated ID already on the wire. The first
      // real ID may arrive late, but two different real IDs at one index are ambiguous.
      block.id = toolMetadata(toolIndex, "id", block.id, id);
      block.name = toolMetadata(toolIndex, "name", block.name, name);
      if (arguments != null && !arguments.isEmpty()) {
        sealTextBlock(); // A metadata-only update for an existing tool is not a text boundary.
        reserve(arguments.length());
        block.arguments.append(arguments);
        writeFragment(block, arguments);
      }
      drainBlocks();
    }

    private String toolMetadata(int index, String field, String previous, String value) {
      if (blank(value)) {
        return previous;
      }
      if (previous == null) {
        reserve(value.length());
        return value;
      }
      if (!previous.equals(value)) {
        throw CmaasErrors.of("tool call at index " + index + " has conflicting " + field);
      }
      return previous;
    }

    private StreamBlock enqueue(String kind) {
      if (blocks.size() >= MAX_PENDING_BLOCKS) {
        throw CmaasErrors.of("too many pending Anthropic content blocks");
      }
      StreamBlock block = new StreamBlock(kind);
      blocks.addLast(block);
      return block;
    }

    private void reserve(int chars) {
      if (chars > MAX_BUFFERED_CHARS - bufferedChars) {
        throw CmaasErrors.of("Anthropic stream exceeded the buffered content limit");
      }
      bufferedChars += chars;
    }

    private void writeFragment(StreamBlock block, String fragment) {
      if (block.index != -1) {
        emitFragment(block, fragment);
      } else {
        reserve(FRAGMENT_OVERHEAD);
        if (!block.isTool()) {
          reserve(fragment.length());
        }
        block.pending.addLast(fragment);
      }
    }

    private void drainBlocks() {
      while (!blocks.isEmpty() && !emitter.isCancelled()) {
        StreamBlock block = blocks.peekFirst();
        if (block.index == -1) {
          if (block.isTool() && blank(block.name)) {
            return;
          }
          startBlock(block);
          while (!block.pending.isEmpty() && !emitter.isCancelled()) {
            String fragment = block.pending.removeFirst();
            bufferedChars -= FRAGMENT_OVERHEAD;
            if (!block.isTool()) {
              bufferedChars -= fragment.length();
            }
            emitFragment(block, fragment);
          }
        }
        if (!block.sealed || emitter.isCancelled()) {
          return;
        }
        if ("thinking".equals(block.kind)) {
          writeDelta(block.index, "signature", "signature", "");
        }
        JsonObject stop = new JsonObject();
        stop.addProperty("type", "content_block_stop");
        stop.addProperty("index", block.index);
        emit("content_block_stop", stop);
        blocks.removeFirst();
      }
    }

    private void startBlock(StreamBlock block) {
      block.index = nextIndex++;
      JsonObject content = new JsonObject();
      content.addProperty("type", block.kind);
      if (block.isTool()) {
        content.addProperty("id", block.id == null ? "toolu_" + UUID.randomUUID() : block.id);
        content.addProperty("name", block.name);
        content.add("input", new JsonObject());
      } else {
        content.addProperty(block.kind, "");
        if ("thinking".equals(block.kind)) {
          content.addProperty("signature", "");
        }
      }
      contentBlockStart(block.index, content);
    }

    private void emitFragment(StreamBlock block, String fragment) {
      if (block.isTool()) {
        writeDelta(block.index, "input_json", "partial_json", fragment);
      } else {
        writeDelta(block.index, block.kind, block.kind, fragment);
      }
    }

    private void writeDelta(int index, String kind, String field, String fragment) {
      JsonObject delta = new JsonObject();
      delta.addProperty("type", kind + "_delta");
      delta.addProperty(field, fragment);
      contentBlockDelta(index, delta);
    }

    private void contentBlockStart(int index, JsonObject block) {
      JsonObject event = new JsonObject();
      event.addProperty("type", "content_block_start");
      event.addProperty("index", index);
      event.add("content_block", block);
      emit("content_block_start", event);
    }

    private void contentBlockDelta(int index, JsonObject delta) {
      JsonObject event = new JsonObject();
      event.addProperty("type", "content_block_delta");
      event.addProperty("index", index);
      event.add("delta", delta);
      emit("content_block_delta", event);
    }

    private void emit(String name, JsonObject payload) {
      if (!emitter.isCancelled()) {
        emitter.onNext("event: " + name + "\ndata: " + payload + "\n\n");
      }
    }
  }

  private static boolean blank(String value) {
    return value == null || value.trim().isEmpty();
  }

  private static boolean validToolArguments(StringBuilder arguments) {
    if (arguments.length() == 0) {
      return true; // No argument deltas means the initial {} is the tool input.
    }
    if (!hasValidJsonEscapes(arguments)) {
      return false;
    }
    // JsonParser.parseString switches Gson to lenient mode. Use the strict reader instead and
    // avoid recursive parsing; only the structure, not parameter values, matters here.
    try (JsonReader reader = new JsonReader(new StringReader(arguments.toString()))) {
      if (reader.peek() != JsonToken.BEGIN_OBJECT) {
        return false;
      }
      reader.skipValue();
      return reader.peek() == JsonToken.END_DOCUMENT;
    } catch (IOException | IllegalStateException | NumberFormatException e) {
      return false;
    }
  }

  /** Gson 2.8.x accepts raw controls and some non-JSON escapes even in strict mode. */
  private static boolean hasValidJsonEscapes(CharSequence json) {
    boolean inString = false;
    for (int i = 0; i < json.length(); i++) {
      char ch = json.charAt(i);
      if (inString && ch == '\\') {
        if (++i == json.length() || "\"\\/bfnrtu".indexOf(json.charAt(i)) < 0) {
          return false;
        }
      } else if (ch == '"') {
        inString = !inString;
      } else if (ch < 0x20 && (inString || (ch != '\t' && ch != '\r' && ch != '\n'))) {
        return false;
      }
    }
    return !inString;
  }

  // ==================================================================
  // Error mapping (Go: writeAnthropicError / writeSDKError)
  // ==================================================================

  /** Anthropic error envelope JSON for a failed request, mirroring the Go proxy's mapping. */
  static String errorJson(Throwable error, String requestId) {
    String backendRequestId = CmaasErrors.requestIdFrom(error);
    if (backendRequestId != null && !backendRequestId.isEmpty()) {
      requestId = backendRequestId;
    }
    if (requestId == null || requestId.isEmpty()) {
      requestId = UUID.randomUUID().toString();
    }
    JsonObject detail = new JsonObject();
    detail.addProperty("type", errorType(error));
    detail.addProperty("message", errorMessage(error));
    JsonObject envelope = new JsonObject();
    envelope.addProperty("type", "error");
    envelope.add("error", detail);
    envelope.addProperty("id", "msg_" + requestId);
    envelope.addProperty("request_id", requestId);
    return envelope.toString();
  }

  /** HTTP status for {@link #errorJson}: 400 for validation, the upstream status otherwise. */
  static int errorStatus(Throwable error) {
    return CmaasErrors.statusFrom(error, 500);
  }

  /** Go: anthropicErrorType + anthropicSDKErrorDetails. */
  private static String errorType(Throwable error) {
    if (error instanceof ValidationException) {
      return "InvalidParameter";
    }
    int status = errorStatus(error);
    String explicit = CmaasErrors.codeFrom(error);
    if (explicit != null && !explicit.isEmpty()) {
      return explicit;
    }
    if (status == 401) {
      return "InvalidApiKey";
    }
    if (status == 413) {
      return "BadRequest.TooLarge";
    }
    if (status >= 400 && status < 500) {
      return "InvalidParameter";
    }
    return "api_error";
  }

  private static String errorMessage(Throwable error) {
    if (error instanceof ApiStatusException && error.getMessage() != null) {
      return error.getMessage();
    }
    String message = error.getMessage();
    return "inference error: " + (message == null ? error.toString() : message);
  }

  // ==================================================================
  // Small typed helpers
  // ==================================================================

  private static boolean hasValue(JsonElement value) {
    return value != null && !value.isJsonNull();
  }

  private static JsonObject objectValue(JsonElement value) {
    return value != null && value.isJsonObject() ? value.getAsJsonObject() : null;
  }

  private static String stringOrNull(JsonElement value) {
    if (value == null
        || value.isJsonNull()
        || !value.isJsonPrimitive()
        || !value.getAsJsonPrimitive().isString()) {
      return null;
    }
    return value.getAsString();
  }

  /** Integral JSON numbers only; rejects strings, booleans, and non-integral doubles. */
  private static Long longOrNull(JsonElement value) {
    if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
      return null;
    }
    try {
      return value.getAsBigDecimal().longValueExact();
    } catch (ArithmeticException e) {
      return null;
    }
  }

  private static Double doubleOrNull(JsonElement value) {
    if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
      return null;
    }
    return value.getAsDouble();
  }

  private static long longValue(JsonElement value) {
    Long parsed = longOrNull(value);
    return parsed == null ? 0 : parsed;
  }

  private static JsonObject firstChoice(JsonObject output) {
    if (output == null || !output.has("choices") || !output.get("choices").isJsonArray()) {
      return null;
    }
    JsonArray choices = output.getAsJsonArray("choices");
    if (choices.size() == 0 || !choices.get(0).isJsonObject()) {
      return null;
    }
    return choices.get(0).getAsJsonObject();
  }

  private static String requestIdOr(JsonObject frame) {
    String requestId = stringOrNull(frame.get("request_id"));
    if (requestId != null && !requestId.isEmpty()) {
      return requestId;
    }
    return null;
  }

  /** Formats a number the way Go's %v renders float64 (2.0 prints as "2"). */
  private static String goNumber(double value) {
    if (value == Math.floor(value) && !Double.isInfinite(value) && Math.abs(value) < 1e15) {
      return Long.toString((long) value);
    }
    return Double.toString(value);
  }
}
