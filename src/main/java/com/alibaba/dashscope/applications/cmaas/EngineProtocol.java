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
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.reactivex.disposables.Disposable;
import io.reactivex.processors.PublishProcessor;

/** Validates a plaintext request in the selected wire protocol and yields its gateway envelope. */
final class EngineProtocol {
  private final CmaasProtocolProxy.ParsedRequest chat;
  private final AnthropicMessages.Parsed anthropic;

  private EngineProtocol(
      CmaasProtocolProxy.ParsedRequest chat, AnthropicMessages.Parsed anthropic) {
    this.chat = chat;
    this.anthropic = anthropic;
  }

  static final class Parsed {
    final CmaasJsonClient.Envelope envelope;
    final EngineProtocol protocol;

    Parsed(CmaasJsonClient.Envelope envelope, EngineProtocol protocol) {
      this.envelope = envelope;
      this.protocol = protocol;
    }
  }

  static Parsed parse(String json, CmaasEngine.Protocol protocol) {
    if (protocol == null) {
      throw new ValidationException("protocol is required");
    }
    if (json == null || json.trim().isEmpty()) {
      throw new ValidationException("plaintext request JSON is required");
    }
    JsonObject body;
    try {
      JsonElement value = JsonParser.parseString(json);
      if (value == null || !value.isJsonObject()) {
        throw new ValidationException("request is not a JSON object");
      }
      body = value.getAsJsonObject();
    } catch (RuntimeException e) {
      throw new ValidationException("failed to parse request JSON: " + CmaasErrors.message(e), e);
    }
    if (protocol == CmaasEngine.Protocol.DASHSCOPE) {
      CmaasJsonClient.Envelope parsed = CmaasJsonClient.parseEnvelope(json);
      ensureStreamOptions(parsed.envelope);
      return new Parsed(parsed, new EngineProtocol(null, null));
    }
    JsonElement streamValue = body.get("stream");
    if (streamValue != null
        && !streamValue.isJsonNull()
        && (!streamValue.isJsonPrimitive() || !streamValue.getAsJsonPrimitive().isBoolean())) {
      throw new ValidationException("stream must be a boolean");
    }
    boolean stream = streamValue != null && !streamValue.isJsonNull() && streamValue.getAsBoolean();
    CmaasProtocolProxy.ParsedRequest chat = null;
    AnthropicMessages.Parsed anthropic = null;
    JsonObject envelope;
    if (protocol == CmaasEngine.Protocol.OPENAI_CHAT_COMPLETION) {
      chat = CmaasProtocolProxy.parseRequest(json, stream);
      envelope = chat.envelope;
    } else if (protocol == CmaasEngine.Protocol.ANTHROPIC_MESSAGES) {
      anthropic = AnthropicMessages.toEnvelope(json, stream);
      envelope = anthropic.envelope;
    } else {
      throw new ValidationException("protocol must be correct");
    }
    if (stream) {
      ensureStreamOptions(envelope);
    }
    CmaasJsonClient.Envelope parsed = CmaasJsonClient.parseEnvelope(envelope.toString());
    // Keep response settings, not prompts or tool schemas, on completed request handles.
    if (chat != null) {
      JsonObject settings = new JsonObject();
      JsonObject parameters = envelope.getAsJsonObject("parameters");
      for (String key :
          new String[] {"tool_choice", "parallel_tool_calls", "top_logprobs", "stream_options"}) {
        if (parameters.has(key)) {
          settings.add(key, parameters.get(key).deepCopy());
        }
      }
      JsonObject responseEnvelope = new JsonObject();
      responseEnvelope.add("parameters", settings);
      chat =
          new CmaasProtocolProxy.ParsedRequest(responseEnvelope, chat.model, chat.legacyFunctions);
    } else {
      anthropic =
          new AnthropicMessages.Parsed(new JsonObject(), anthropic.model, anthropic.toolChoiceNone);
    }
    return new Parsed(parsed, new EngineProtocol(chat, anthropic));
  }

  boolean is(CmaasEngine.Protocol protocol) {
    CmaasEngine.Protocol own =
        chat != null
            ? CmaasEngine.Protocol.OPENAI_CHAT_COMPLETION
            : anthropic != null
                ? CmaasEngine.Protocol.ANTHROPIC_MESSAGES
                : CmaasEngine.Protocol.DASHSCOPE;
    return own == protocol;
  }

  /**
   * Defaults {@code parameters.stream_options} to {@code {"include_usage": true}} for streaming
   * envelopes without an explicit object setting, mirroring {@code
   * CmaasInterceptor.defaultStreamOptions} and {@code CmaasJsonClient.forceStreamingParameters} so
   * the gateway reports usage for native and translated streams alike.
   */
  private static void ensureStreamOptions(JsonObject envelope) {
    if (!CmaasEngine.isStream(envelope)) {
      return;
    }
    JsonObject parameters = envelope.getAsJsonObject("parameters");
    JsonElement streamOptions = parameters.get("stream_options");
    if (streamOptions == null || !streamOptions.isJsonObject()) {
      JsonObject options = new JsonObject();
      options.addProperty("include_usage", true);
      parameters.add("stream_options", options);
    }
  }

  /** Rebuilds a decrypted gateway response body in the request's wire protocol. */
  String toResponse(String plaintext) {
    if (chat != null) {
      return CmaasProtocolProxy.toCompletion(plaintext, chat).toString();
    }
    if (anthropic != null) {
      return AnthropicMessages.toMessage(
              JsonParser.parseString(plaintext).getAsJsonObject(),
              anthropic.model,
              anthropic.toolChoiceNone)
          .toString();
    }
    return plaintext;
  }

  Stream newStream() {
    return new Stream();
  }

  /** Per-response translation view over the decrypted native SSE frames. */
  final class Stream {
    private final CmaasProtocolProxy.OpenAiStreamState chatState =
        chat == null ? null : new CmaasProtocolProxy.OpenAiStreamState(chat);
    private final PublishProcessor<String> anthropicChunks;
    private final Disposable subscription;
    private final StringBuilder pending = new StringBuilder();
    private boolean terminated;
    private Throwable translationError;

    Stream() {
      if (anthropic != null) {
        anthropicChunks = PublishProcessor.create();
        subscription =
            AnthropicMessages.toEventStream(
                    anthropicChunks,
                    anthropic.model,
                    anthropic.toolChoiceNone,
                    error -> {
                      translationError = error;
                      terminated = true;
                    })
                .subscribe(
                    pending::append,
                    error ->
                        pending
                            .append("event: error\ndata: ")
                            .append(
                                AnthropicMessages.errorJson(
                                    error, CmaasErrors.requestIdFrom(error)))
                            .append("\n\n"));
      } else {
        anthropicChunks = null;
        subscription = null;
      }
    }

    String translate(String plaintext, boolean terminal, Throwable error) {
      if (chat == null && anthropic == null) {
        return plaintext;
      }
      if (terminated) {
        return "";
      }
      if (error != null) {
        terminated = true;
        if (chat != null) {
          ApiStatusException failure =
              error instanceof ApiStatusException
                  ? (ApiStatusException) error
                  : CmaasErrors.of(CmaasErrors.message(error), error);
          pending
              .append("data: ")
              .append(
                  EncryptedInferenceTransformer.openAiErrorJson(
                      failure.getStatusCode() == null ? 0 : failure.getStatusCode(),
                      failure.getCode(),
                      failure.getMessage(),
                      CmaasErrors.requestIdFrom(failure)))
              .append("\n\ndata: [DONE]\n\n");
        } else {
          anthropicChunks.onError(error);
        }
      } else {
        for (String line : plaintext.split("\n")) {
          String trimmed = line.trim();
          if (!trimmed.startsWith("data:")) {
            continue;
          }
          String data = trimmed.substring(5).trim();
          if ("[DONE]".equals(data)) {
            continue;
          }
          if (chat != null) {
            JsonObject chunk = chatState.chunk(data);
            if (chunk.getAsJsonArray("choices").size() > 0) {
              pending.append("data: ").append(chunk).append("\n\n");
            }
          } else {
            anthropicChunks.onNext(data);
            if (terminated) {
              break;
            }
          }
        }
        if (terminal && !terminated) {
          terminated = true;
          if (chat != null) {
            JsonObject usage = chatState.finishUsage();
            if (usage != null) {
              pending.append("data: ").append(usage).append("\n\n");
            }
            pending.append("data: [DONE]\n\n");
          } else {
            anthropicChunks.onComplete();
          }
        }
      }
      String result = pending.toString();
      pending.setLength(0);
      return result;
    }

    Throwable translationError() {
      return translationError;
    }

    void close() {
      if (subscription != null) {
        subscription.dispose();
      }
      pending.setLength(0);
    }
  }
}
