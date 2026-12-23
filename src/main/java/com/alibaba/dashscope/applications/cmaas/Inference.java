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

import com.alibaba.dashscope.applications.cmaas.model.ChatCompletionChoice;
import com.alibaba.dashscope.applications.cmaas.model.ChatCompletionChunk;
import com.alibaba.dashscope.applications.cmaas.model.ChatCompletionRequest;
import com.alibaba.dashscope.applications.cmaas.model.ChatCompletionStreamOptions;
import com.alibaba.dashscope.applications.cmaas.model.ImageURL;
import com.alibaba.dashscope.applications.cmaas.model.Message;
import com.alibaba.dashscope.applications.cmaas.model.MessageContentBase;
import com.alibaba.dashscope.applications.cmaas.model.MessageContentImageURL;
import com.alibaba.dashscope.applications.cmaas.model.MessageContentText;
import com.alibaba.dashscope.applications.cmaas.model.TokenUsage;
import com.alibaba.dashscope.applications.cmaas.model.ToolCallFunction;
import com.alibaba.dashscope.applications.cmaas.model.ToolFunction;
import com.alibaba.dashscope.applications.cmaas.utils.CmaasProtocol;
import com.alibaba.dashscope.applications.cmaas.utils.Json;
import com.alibaba.dashscope.errors.ApiStatusException;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;

/** Core inference request/response processing (port of {@code sdk/inference.go}). */
final class Inference {

  static final String ENCRYPTED_BACKEND_ERROR_STATUS_PREFIX = "cmaas_encrypted_error:v1:";

  /** Fields whose values are encrypted before they are put on the wire. */
  static final java.util.Set<String> ENCRYPTED_PARAMETER_KEYS =
      java.util.Collections.unmodifiableSet(
          new java.util.HashSet<>(
              java.util.Arrays.asList(
                  "tools", "tool_choice", "response_format", "stop", "stop_token_ids")));

  /** Plaintext protocol controls accepted on the confidential wire. */
  private static final java.util.Set<String> PLAINTEXT_PARAMETER_KEYS =
      java.util.Collections.unmodifiableSet(
          new java.util.HashSet<>(
              java.util.Arrays.asList(
                  "stream",
                  "temperature",
                  "top_p",
                  "top_k",
                  "max_tokens",
                  "frequency_penalty",
                  "presence_penalty",
                  "repetition_penalty",
                  "thinking_token_budget",
                  "reasoning_effort",
                  "logprobs",
                  "top_logprobs",
                  "n",
                  "seed",
                  "stream_options",
                  "parallel_tool_calls",
                  "chat_template_kwargs")));

  /**
   * Keys allowed inside the plaintext chat_template_kwargs extension map. Go's proxies forward this
   * bag verbatim, and Go's Anthropic proxy synthesises both aliases of the thinking switch
   * (anthropic-proxy/main.go applyMessageParameters), so both must survive here or Anthropic
   * thinking requests diverge from the Go delivery. Anything else is dropped (raw envelopes) or
   * rejected (typed requests): the bag is plaintext on the wire, so it is not an open extension
   * map.
   */
  static final java.util.Set<String> CHAT_TEMPLATE_KWARG_KEYS =
      java.util.Collections.unmodifiableSet(
          new java.util.HashSet<>(java.util.Arrays.asList("enable_thinking", "thinking")));

  /** Parameter keys the SDK owns and callers may not inject through extension maps. */
  private static final java.util.Set<String> RESERVED_PARAMETERS =
      new java.util.HashSet<>(
          java.util.Arrays.asList(
              "messages",
              "tools",
              "tool_choice",
              "response_format",
              "stop",
              "stop_token_ids",
              "session_key_id",
              "action",
              "protocol_version"));

  private Inference() {}

  /** Serializes the request into the CMaaS parameters map and encrypts sensitive fields. */
  static Map<String, Object> buildParameters(ChatCompletionRequest req, byte[] sessionKey) {
    // Number-preserving conversion: Gson's Map binding would send max_tokens 100 as 100.0, which
    // the gateway's typed integer fields reject.
    Map<String, Object> params = Json.toMap(Json.valueToTree(req));

    if (req.getTools() != null && !req.getTools().isEmpty()) {
      byte[] raw = Json.toJsonBytes(req.getTools());
      params.put(
          "tools",
          ContentCrypto.encryptContent(
              new String(raw, java.nio.charset.StandardCharsets.UTF_8), sessionKey));
    }
    if (req.getToolChoice() != null && !req.getToolChoice().isJsonNull()) {
      params.put(
          "tool_choice", ContentCrypto.encryptContent(req.getToolChoice().toString(), sessionKey));
    }
    if (req.getResponseFormat() != null && !req.getResponseFormat().isJsonNull()) {
      params.put(
          "response_format",
          ContentCrypto.encryptContent(req.getResponseFormat().toString(), sessionKey));
    }
    if (req.getStop() != null && !req.getStop().isEmpty()) {
      byte[] raw = Json.toJsonBytes(req.getStop());
      params.put(
          "stop",
          ContentCrypto.encryptContent(
              new String(raw, java.nio.charset.StandardCharsets.UTF_8), sessionKey));
    }
    if (req.getStopTokenIds() != null && !req.getStopTokenIds().isEmpty()) {
      byte[] raw = Json.toJsonBytes(req.getStopTokenIds());
      params.put(
          "stop_token_ids",
          ContentCrypto.encryptContent(
              new String(raw, java.nio.charset.StandardCharsets.UTF_8), sessionKey));
    }
    validateChatTemplateKwargs(req.getChatTemplateKwargs());
    // Go's typed request has no arbitrary extension map. Reject Java-only extensions rather than
    // silently forwarding an unknown value in plaintext through a confidential transport.
    if (req.getAdditionalProperties() != null && !req.getAdditionalProperties().isEmpty()) {
      String key = req.getAdditionalProperties().keySet().iterator().next();
      if (RESERVED_PARAMETERS.contains(key)) {
        throw new ValidationException(
            "additionalProperties must not override the SDK-managed parameter \""
                + key
                + "\"; use the typed request field instead");
      }
      throw new ValidationException(
          "additionalProperties are not supported by confidential inference; unknown parameter \""
              + key
              + "\" would be sent without application-layer encryption");
    }
    return params;
  }

  /** Drops unknown raw-envelope parameters and validates the remaining plaintext extension map. */
  static void sanitizeRawParameters(JsonObject parameters) {
    if (parameters == null) {
      return;
    }
    java.util.List<String> keys = new ArrayList<>();
    for (Map.Entry<String, JsonElement> entry : parameters.entrySet()) {
      keys.add(entry.getKey());
    }
    for (String key : keys) {
      if (!ENCRYPTED_PARAMETER_KEYS.contains(key) && !PLAINTEXT_PARAMETER_KEYS.contains(key)) {
        parameters.remove(key);
      }
    }
    JsonElement kwargs = parameters.get("chat_template_kwargs");
    if (kwargs != null && !kwargs.isJsonNull()) {
      if (!kwargs.isJsonObject()) {
        throw new ValidationException("chat_template_kwargs must be an object");
      }
      JsonObject normalized = new JsonObject();
      for (Map.Entry<String, JsonElement> entry : kwargs.getAsJsonObject().entrySet()) {
        if (!CHAT_TEMPLATE_KWARG_KEYS.contains(entry.getKey())) {
          continue;
        }
        JsonElement value = entry.getValue();
        if (value == null || value.isJsonNull()) {
          continue;
        }
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) {
          throw new ValidationException(
              "chat_template_kwargs." + entry.getKey() + " must be boolean");
        }
        normalized.add(entry.getKey(), value.deepCopy());
      }
      if (normalized.size() == 0) {
        parameters.remove("chat_template_kwargs");
      } else {
        parameters.add("chat_template_kwargs", normalized);
      }
    }
  }

  private static void validateChatTemplateKwargs(Map<String, Object> kwargs) {
    if (kwargs == null || kwargs.isEmpty()) {
      return;
    }
    for (Map.Entry<String, Object> entry : kwargs.entrySet()) {
      if (!CHAT_TEMPLATE_KWARG_KEYS.contains(entry.getKey())) {
        throw new ValidationException(
            "unsupported chat_template_kwargs field \"" + entry.getKey() + "\"");
      }
      if (!(entry.getValue() instanceof Boolean)) {
        throw new ValidationException(
            "chat_template_kwargs." + entry.getKey() + " must be boolean");
      }
    }
  }

  /** Encrypts the session-key-protected fields of outbound messages. */
  static List<Message> encryptOutboundMessages(List<Message> in, byte[] sessionKey) {
    List<Message> out = new ArrayList<>();
    for (int i = 0; i < in.size(); i++) {
      Message msg = in.get(i);
      Message encrypted = new Message();
      encrypted.setRole(msg.getRole());
      encrypted.setToolCallId(msg.getToolCallId());

      if (msg.getContents() != null && !msg.getContents().isEmpty()) {
        encrypted.setContents(encryptContentParts(i, msg.getContents(), sessionKey));
      } else if (msg.getContent() != null && !msg.getContent().isEmpty()) {
        try {
          encrypted.setContent(ContentCrypto.encryptContent(msg.getContent(), sessionKey));
        } catch (ApiStatusException e) {
          throw CmaasErrors.of(
              "failed to encrypt message " + i + " content: " + CmaasErrors.message(e), e);
        }
      } else {
        // The wire contract carries content on every message, including tool-call-only assistant
        // turns; the message adapter drops a null content field.
        encrypted.setContent("");
      }
      if (msg.getReasoningContent() != null && !msg.getReasoningContent().isEmpty()) {
        if (!"assistant".equals(msg.getRole())) {
          throw new ValidationException(
              "messages[" + i + "].reasoning_content is only supported for assistant messages");
        }
        try {
          encrypted.setReasoningContent(
              ContentCrypto.encryptContent(msg.getReasoningContent(), sessionKey));
        } catch (ApiStatusException e) {
          throw CmaasErrors.of(
              "failed to encrypt message " + i + " reasoning_content: " + CmaasErrors.message(e),
              e);
        }
      }
      if (msg.getToolCalls() != null && !msg.getToolCalls().isEmpty()) {
        List<ToolCallFunction> encryptedCalls = new ArrayList<>();
        for (int j = 0; j < msg.getToolCalls().size(); j++) {
          ToolCallFunction tc = msg.getToolCalls().get(j);
          ToolCallFunction call = new ToolCallFunction();
          call.setIndex(tc.getIndex());
          call.setId(tc.getId());
          call.setType(tc.getType());
          call.setFunction(call.new CallFunction());
          if (tc.getFunction() != null) {
            if (tc.getFunction().getName() != null && !tc.getFunction().getName().isEmpty()) {
              try {
                call.getFunction()
                    .setName(ContentCrypto.encryptContent(tc.getFunction().getName(), sessionKey));
              } catch (ApiStatusException e) {
                throw CmaasErrors.of(
                    "failed to encrypt message "
                        + i
                        + " tool_call "
                        + j
                        + " name: "
                        + CmaasErrors.message(e),
                    e);
              }
            }
            if (tc.getFunction().getArguments() != null
                && !tc.getFunction().getArguments().isEmpty()) {
              try {
                call.getFunction()
                    .setArguments(
                        ContentCrypto.encryptContent(tc.getFunction().getArguments(), sessionKey));
              } catch (ApiStatusException e) {
                throw CmaasErrors.of(
                    "failed to encrypt message "
                        + i
                        + " tool_call "
                        + j
                        + " arguments: "
                        + CmaasErrors.message(e),
                    e);
              }
            }
          }
          encryptedCalls.add(call);
        }
        encrypted.setToolCalls(encryptedCalls);
      }
      out.add(encrypted);
    }
    return out;
  }

  private static List<MessageContentBase> encryptContentParts(
      int messageIndex, List<MessageContentBase> in, byte[] sessionKey) {
    List<MessageContentBase> out = new ArrayList<>();
    for (int i = 0; i < in.size(); i++) {
      MessageContentBase part = in.get(i);
      if (part instanceof MessageContentText) {
        MessageContentText textPart = (MessageContentText) part;
        String text = textPart.getText();
        if (text != null && !text.isEmpty()) {
          try {
            text = ContentCrypto.encryptContent(text, sessionKey);
          } catch (ApiStatusException e) {
            throw CmaasErrors.of(
                "failed to encrypt message "
                    + messageIndex
                    + " content part "
                    + i
                    + " text: "
                    + CmaasErrors.message(e),
                e);
          }
        }
        out.add(
            MessageContentText.builder()
                .type(textPart.getType())
                .text(text)
                .cacheControl(textPart.getCacheControl())
                .build());
      } else if (part instanceof MessageContentImageURL) {
        MessageContentImageURL imagePart = (MessageContentImageURL) part;
        ImageURL imageUrl = imagePart.getImageURL();
        if (imageUrl == null || imageUrl.getUrl() == null || imageUrl.getUrl().isEmpty()) {
          throw new ValidationException(
              "messages[" + messageIndex + "].content[" + i + "].image_url.url is required");
        }
        String encryptedUrl;
        try {
          encryptedUrl = ImageInput.encrypt(imageUrl.getUrl(), sessionKey);
        } catch (ValidationException e) {
          throw new ValidationException(
              "invalid messages["
                  + messageIndex
                  + "].content["
                  + i
                  + "].image_url.url: "
                  + CmaasErrors.message(e),
              e);
        } catch (RuntimeException e) {
          throw CmaasErrors.of(
              "failed to encrypt message "
                  + messageIndex
                  + " content part "
                  + i
                  + " image_url.url: "
                  + CmaasErrors.message(e),
              e);
        }
        out.add(
            MessageContentImageURL.builder()
                .type(imagePart.getType())
                .imageURL(ImageURL.builder().url(encryptedUrl).detail(imageUrl.getDetail()).build())
                .build());
      } else {
        throw new ValidationException(
            "unsupported messages["
                + messageIndex
                + "].content["
                + i
                + "].type \""
                + (part == null ? "" : part.getType())
                + "\"");
      }
    }
    return out;
  }

  static List<ToolCallFunction> decryptToolCalls(
      List<ToolCallFunction> toolCalls, byte[] sessionKey) {
    if (toolCalls == null || toolCalls.isEmpty()) {
      return null;
    }
    List<ToolCallFunction> out = new ArrayList<>();
    for (int i = 0; i < toolCalls.size(); i++) {
      ToolCallFunction tc = toolCalls.get(i);
      ToolCallFunction copy = new ToolCallFunction();
      copy.setIndex(tc.getIndex());
      copy.setId(tc.getId());
      copy.setType(tc.getType());
      ToolCallFunction.CallFunction function = copy.new CallFunction();
      copy.setFunction(function);
      if (tc.getFunction() != null) {
        if (tc.getFunction().getName() != null && !tc.getFunction().getName().isEmpty()) {
          try {
            function.setName(ContentCrypto.decryptContent(tc.getFunction().getName(), sessionKey));
          } catch (ApiStatusException e) {
            throw CmaasErrors.of(
                "failed to decrypt tool_call " + i + " name: " + CmaasErrors.message(e), e);
          }
        }
        if (tc.getFunction().getArguments() != null && !tc.getFunction().getArguments().isEmpty()) {
          try {
            function.setArguments(
                ContentCrypto.decryptContent(tc.getFunction().getArguments(), sessionKey));
          } catch (ApiStatusException e) {
            throw CmaasErrors.of(
                "failed to decrypt tool_call " + i + " arguments: " + CmaasErrors.message(e), e);
          }
        }
      }
      out.add(copy);
    }
    return out;
  }

  static boolean isErrorResponse(DashScopeMessage resp) {
    DashScopeMessage.DashScopeHeader header = resp.header;
    if (header == null) {
      return false;
    }
    if ("task-failed".equals(header.event)
        || (header.errorName != null && !header.errorName.isEmpty())) {
      return true;
    }
    if (header.statusCode >= 400) {
      return true;
    }
    return header.statusName != null
        && !header.statusName.isEmpty()
        && !"Success".equals(header.statusName);
  }

  /** Converts a CMaaS error frame into an {@link ApiStatusException}. */
  static ApiStatusException responseError(DashScopeMessage resp, byte[] sessionKey) {
    DashScopeMessage.DashScopeHeader header = resp.header;
    int statusCode = header.statusCode;
    String code = header.errorName;
    if (code == null || code.isEmpty()) {
      code = header.errorCode;
    }
    if (code == null || code.isEmpty()) {
      code = header.statusName;
    }
    String message = header.errorMessage;
    if (message == null || message.isEmpty()) {
      message = header.statusMessage;
    }
    DecryptResult decrypted = decryptEncryptedErrorStatus(message, sessionKey);
    if (decrypted.encrypted) {
      if (decrypted.error != null) {
        throw CmaasErrors.of(
            "failed to decrypt error message: " + CmaasErrors.message(decrypted.error),
            decrypted.error);
      }
      return CmaasErrors.of(statusCode, code, decrypted.plaintext, null);
    }
    return CmaasErrors.of(statusCode, code, message, null);
  }

  static int statusCodeForErrorCode(String code) {
    if (code == null) {
      return 0;
    }
    switch (code) {
      case "InvalidParameter":
        return 400;
      case "UnprocessableEntity":
      case "SessionKeyUnavailable":
        return 422;
      case "SessionKeyLimitExceeded":
        return 429;
      case "InternalError":
        return 500;
      default:
        return 0;
    }
  }

  private static final class DecryptResult {
    final String plaintext;
    final boolean encrypted;
    final Throwable error;

    DecryptResult(String plaintext, boolean encrypted, Throwable error) {
      this.plaintext = plaintext;
      this.encrypted = encrypted;
      this.error = error;
    }
  }

  private static DecryptResult decryptEncryptedErrorStatus(String message, byte[] sessionKey) {
    if (message == null || !message.startsWith(ENCRYPTED_BACKEND_ERROR_STATUS_PREFIX)) {
      return new DecryptResult(null, false, null);
    }
    String encrypted = message.substring(ENCRYPTED_BACKEND_ERROR_STATUS_PREFIX.length());
    try {
      return new DecryptResult(ContentCrypto.decryptContent(encrypted, sessionKey), true, null);
    } catch (ApiStatusException e) {
      return new DecryptResult(null, true, e);
    }
  }

  static DashScopeMessage buildInferenceRequest(
      byte[] sessionKey,
      String sessionKeyId,
      String model,
      ModelRoute route,
      ChatCompletionRequest req) {
    List<Message> encryptedMessages = encryptOutboundMessages(req.getMessages(), sessionKey);
    Map<String, Object> parameters = buildParameters(req, sessionKey);

    Map<String, Object> input = new LinkedHashMap<>();
    input.put("messages", encryptedMessages);
    input.put("action", "inference");
    input.put("protocol_version", CmaasProtocol.CURRENT_PROTOCOL_VERSION);
    if (sessionKeyId != null && !sessionKeyId.isEmpty()) {
      input.put("session_key_id", sessionKeyId);
    }

    DashScopeMessage.DashScopePayload payload = new DashScopeMessage.DashScopePayload();
    payload.taskGroup = route.getTaskGroup();
    payload.task = route.getTask();
    payload.function = route.getFunction();
    payload.model = model;
    payload.input = input;
    payload.parameters = parameters;
    return new DashScopeMessage(null, payload);
  }

  static List<ChatCompletionChoice> decryptResponseChoices(
      List<InferenceOutput.InferenceChoice> choices, byte[] sessionKey) {
    List<ChatCompletionChoice> decryptedChoices = new ArrayList<>();
    for (InferenceOutput.InferenceChoice choice : choices) {
      if (choice.getMessage() == null) {
        throw CmaasErrors.of("no message in choice " + choice.getIndex());
      }
      ResponseMessage message = choice.getMessage();

      String decryptedContent =
          decryptIfPresent(message.getContent(), sessionKey, choice.getIndex(), "response choice");
      String decryptedReasoningContent =
          decryptIfPresent(
              message.getReasoningContent(),
              sessionKey,
              choice.getIndex(),
              "reasoning response choice");
      String decryptedReasoning =
          decryptIfPresent(
              message.getReasoning(), sessionKey, choice.getIndex(), "reasoning response choice");

      JsonElement decryptedLogprobs;
      JsonElement decryptedMatchedStop;
      List<ToolCallFunction> decryptedToolCalls;
      try {
        decryptedLogprobs = decryptLogprobs(choice.getLogprobs(), sessionKey);
      } catch (ApiStatusException e) {
        throw CmaasErrors.of(
            "failed to decrypt logprobs response choice "
                + choice.getIndex()
                + ": "
                + CmaasErrors.message(e),
            e);
      }
      try {
        decryptedMatchedStop = decryptMatchedStop(choice.getMatchedStop(), sessionKey);
      } catch (ApiStatusException e) {
        throw CmaasErrors.of(
            "failed to decrypt matched_stop response choice "
                + choice.getIndex()
                + ": "
                + CmaasErrors.message(e),
            e);
      }
      try {
        decryptedToolCalls = decryptToolCalls(message.getToolCalls(), sessionKey);
      } catch (ApiStatusException e) {
        throw CmaasErrors.of(
            "failed to decrypt tool_calls response choice "
                + choice.getIndex()
                + ": "
                + CmaasErrors.message(e),
            e);
      }

      ChatCompletionChoice result = new ChatCompletionChoice();
      result.setIndex(choice.getIndex());
      result.setContent(decryptedContent);
      result.setReasoningContent(decryptedReasoningContent);
      result.setReasoning(decryptedReasoning);
      result.setFinishReason(choice.getFinishReason());
      result.setMatchedStop(decryptedMatchedStop);
      result.setLogprobs(decryptedLogprobs);
      result.setToolCalls(decryptedToolCalls);
      decryptedChoices.add(result);
    }
    return decryptedChoices;
  }

  private static String decryptIfPresent(String value, byte[] sessionKey, int index, String label) {
    if (value == null || value.isEmpty()) {
      return null;
    }
    try {
      return ContentCrypto.decryptContent(value, sessionKey);
    } catch (ApiStatusException e) {
      throw CmaasErrors.of(
          "failed to decrypt " + label + " " + index + ": " + CmaasErrors.message(e), e);
    }
  }

  static ChatCompletion completionFromInferenceResponse(
      InferenceOutput output, TokenUsage usage, byte[] sessionKey, AttestationResult attestation) {
    List<ChatCompletionChoice> decryptedChoices =
        decryptResponseChoices(output.getChoices(), sessionKey);
    ChatCompletion completion = new ChatCompletion();
    completion.setChoices(decryptedChoices);
    completion.setUsage(usage);
    completion.setAttestation(attestation);
    if (!decryptedChoices.isEmpty()) {
      ChatCompletionChoice first = decryptedChoices.get(0);
      completion.setContent(first.getContent());
      completion.setReasoningContent(first.getReasoningContent());
      completion.setReasoning(first.getReasoning());
      completion.setFinishReason(first.getFinishReason());
      completion.setMatchedStop(first.getMatchedStop());
      completion.setLogprobs(first.getLogprobs());
      completion.setToolCalls(first.getToolCalls());
    }
    return completion;
  }

  /** Result of handling one stream frame. */
  static final class StreamResult {
    final boolean done;
    final boolean delivered;
    final Throwable error;

    StreamResult(boolean done, boolean delivered, Throwable error) {
      this.done = done;
      this.delivered = delivered;
      this.error = error;
    }
  }

  static StreamResult handleStreamMessage(
      DashScopeMessage resp,
      byte[] sessionKey,
      ChatCompletion completion,
      BlockingQueue<ChatCompletionChunk> chunks) {
    if (isErrorResponse(resp)) {
      return new StreamResult(false, false, responseError(resp, sessionKey));
    }

    // include_usage makes DashScope send a final usage-only frame whose choices list is empty;
    // capture usage before the content-based early return below can drop that frame.
    applyUsage(resp, completion);

    InferenceOutput output;
    try {
      output = Json.treeToValue(resp.payload.output, InferenceOutput.class);
    } catch (Exception e) {
      output = null;
    }
    if (output == null || output.getChoices() == null || output.getChoices().isEmpty()) {
      return new StreamResult(false, false, null);
    }
    if (output.getProtocolVersion() != 0
        && output.getProtocolVersion() != CmaasProtocol.CURRENT_PROTOCOL_VERSION) {
      return new StreamResult(
          false,
          false,
          CmaasErrors.of(
              "unsupported protocol_version in inference response: "
                  + output.getProtocolVersion()));
    }

    boolean delivered = false;
    for (InferenceOutput.InferenceChoice choice : output.getChoices()) {
      if (choice.getDelta() == null) {
        continue;
      }
      ChatCompletionChunk chunk;
      try {
        chunk = decryptStreamChunk(choice, sessionKey);
      } catch (ApiStatusException e) {
        return new StreamResult(false, delivered, e);
      }
      boolean logprobsEmpty =
          chunk.getLogprobs() == null
              || chunk.getLogprobs().isJsonNull()
              || chunk.getLogprobs().toString().trim().equals("null");
      if ((chunk.getToolCalls() == null || chunk.getToolCalls().isEmpty())
          && isEmpty(chunk.getContent())
          && isEmpty(chunk.getReasoningContent())
          && isEmpty(chunk.getReasoning())
          && logprobsEmpty) {
        continue;
      }
      try {
        // A full queue means the consumer fell behind; poll so a consumer-initiated
        // cancelStream() still lets this worker exit instead of parking forever.
        while (!chunks.offer(chunk, 100, java.util.concurrent.TimeUnit.MILLISECONDS)) {
          if (completion.isStreamCancelled()) {
            return new StreamResult(false, delivered, null);
          }
        }
        delivered = true;
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        return new StreamResult(false, delivered, e);
      }
    }

    if (!allChoicesFinished(output.getChoices())) {
      return new StreamResult(false, delivered, null);
    }

    List<ChatCompletionChoice> finishChoices = new ArrayList<>();
    for (InferenceOutput.InferenceChoice choice : output.getChoices()) {
      JsonElement finishLogprobs;
      JsonElement finishMatchedStop;
      try {
        finishLogprobs = decryptLogprobs(choice.getLogprobs(), sessionKey);
      } catch (ApiStatusException e) {
        return new StreamResult(
            false,
            delivered,
            CmaasErrors.of(
                "failed to decrypt finish logprobs for choice "
                    + choice.getIndex()
                    + ": "
                    + CmaasErrors.message(e),
                e));
      }
      try {
        finishMatchedStop = decryptMatchedStop(choice.getMatchedStop(), sessionKey);
      } catch (ApiStatusException e) {
        return new StreamResult(
            false,
            delivered,
            CmaasErrors.of(
                "failed to decrypt finish matched_stop for choice "
                    + choice.getIndex()
                    + ": "
                    + CmaasErrors.message(e),
                e));
      }
      ChatCompletionChoice finishChoice = new ChatCompletionChoice();
      finishChoice.setIndex(choice.getIndex());
      finishChoice.setFinishReason(choice.getFinishReason());
      finishChoice.setMatchedStop(finishMatchedStop);
      finishChoice.setLogprobs(finishLogprobs);
      finishChoices.add(finishChoice);
    }
    completion.setFinishChoices(finishChoices);
    if (!finishChoices.isEmpty()) {
      completion.setFinishReason(finishChoices.get(0).getFinishReason());
      completion.setFinishMatchedStop(finishChoices.get(0).getMatchedStop());
      completion.setFinishLogprobs(finishChoices.get(0).getLogprobs());
    }
    applyUsage(resp, completion);
    return new StreamResult(true, true, null);
  }

  /** Records the frame's usage (if any) on the completion, keeping prior usage on parse errors. */
  private static void applyUsage(DashScopeMessage resp, ChatCompletion completion) {
    if (resp.payload != null && resp.payload.usage != null && !resp.payload.usage.isJsonNull()) {
      try {
        TokenUsage usage = Json.treeToValue(resp.payload.usage, TokenUsage.class);
        completion.setUsage(usage);
      } catch (Exception ignored) {
        // keep prior usage
      }
    }
    completion.getUsage().normalizeInputTokensDetails();
    completion.getUsage().normalizeReasoningTokens();
  }

  private static boolean isEmpty(String value) {
    return value == null || value.isEmpty();
  }

  static boolean allChoicesFinished(List<InferenceOutput.InferenceChoice> choices) {
    if (choices == null || choices.isEmpty()) {
      return false;
    }
    for (InferenceOutput.InferenceChoice choice : choices) {
      if (choice.getFinishReason() == null || choice.getFinishReason().isEmpty()) {
        return false;
      }
    }
    return true;
  }

  /** Parsed inference response (output + usage). */
  static final class ParsedInference {
    final InferenceOutput output;
    final TokenUsage usage;

    ParsedInference(InferenceOutput output, TokenUsage usage) {
      this.output = output;
      this.usage = usage;
    }
  }

  static ParsedInference parseInferenceResponse(DashScopeMessage resp) {
    InferenceOutput output;
    try {
      output = Json.treeToValue(resp.payload.output, InferenceOutput.class);
    } catch (Exception e) {
      throw CmaasErrors.of("failed to parse output: " + CmaasErrors.message(e), e);
    }
    if (output == null) {
      throw CmaasErrors.of("failed to parse output: empty");
    }
    if (output.getProtocolVersion() != 0
        && output.getProtocolVersion() != CmaasProtocol.CURRENT_PROTOCOL_VERSION) {
      throw CmaasErrors.of(
          "unsupported protocol_version in inference response: " + output.getProtocolVersion());
    }
    if (output.getChoices() == null || output.getChoices().isEmpty()) {
      throw CmaasErrors.of("no choices in response");
    }

    TokenUsage usage = new TokenUsage();
    if (resp.payload.usage != null && !resp.payload.usage.isJsonNull()) {
      try {
        usage = Json.treeToValue(resp.payload.usage, TokenUsage.class);
      } catch (Exception ignored) {
        // keep default usage
      }
    }
    usage.normalizeInputTokensDetails();
    usage.normalizeReasoningTokens();

    for (InferenceOutput.InferenceChoice choice : output.getChoices()) {
      if (choice.getMessage() == null) {
        throw CmaasErrors.of("no message in choice " + choice.getIndex());
      }
    }
    return new ParsedInference(output, usage);
  }

  static ChatCompletionChunk decryptStreamChunk(
      InferenceOutput.InferenceChoice choice, byte[] sessionKey) {
    ChatCompletionChunk chunk = new ChatCompletionChunk(choice.getIndex());
    ResponseMessage delta = choice.getDelta();
    if (delta.getContent() != null && !delta.getContent().isEmpty()) {
      try {
        chunk.setContent(ContentCrypto.decryptContent(delta.getContent(), sessionKey));
      } catch (ApiStatusException e) {
        throw CmaasErrors.of("failed to decrypt chunk: " + CmaasErrors.message(e), e);
      }
    }
    if (delta.getReasoningContent() != null && !delta.getReasoningContent().isEmpty()) {
      try {
        chunk.setReasoningContent(
            ContentCrypto.decryptContent(delta.getReasoningContent(), sessionKey));
      } catch (ApiStatusException e) {
        throw CmaasErrors.of("failed to decrypt reasoning chunk: " + CmaasErrors.message(e), e);
      }
    }
    if (delta.getReasoning() != null && !delta.getReasoning().isEmpty()) {
      try {
        chunk.setReasoning(ContentCrypto.decryptContent(delta.getReasoning(), sessionKey));
      } catch (ApiStatusException e) {
        throw CmaasErrors.of("failed to decrypt reasoning chunk: " + CmaasErrors.message(e), e);
      }
    }
    try {
      chunk.setLogprobs(decryptLogprobs(choice.getLogprobs(), sessionKey));
    } catch (ApiStatusException e) {
      throw CmaasErrors.of("failed to decrypt logprobs chunk: " + CmaasErrors.message(e), e);
    }

    if (delta.getToolCalls() != null) {
      List<ToolCallFunction> toolCallDeltas = new ArrayList<>();
      for (int i = 0; i < delta.getToolCalls().size(); i++) {
        ToolCallFunction tc = delta.getToolCalls().get(i);
        int toolCallIndex = tc.getIndex() != null ? tc.getIndex() : i;
        ToolCallFunction toolCall = new ToolCallFunction();
        toolCall.setIndex(toolCallIndex);
        toolCall.setId(tc.getId());
        toolCall.setType(tc.getType() == null ? "function" : tc.getType());
        ToolCallFunction.CallFunction function = toolCall.new CallFunction();
        if (tc.getFunction() != null) {
          if (tc.getFunction().getName() != null && !tc.getFunction().getName().isEmpty()) {
            try {
              function.setName(
                  ContentCrypto.decryptContent(tc.getFunction().getName(), sessionKey));
            } catch (ApiStatusException e) {
              throw CmaasErrors.of(
                  "failed to decrypt choice "
                      + choice.getIndex()
                      + " tool_call "
                      + toolCallIndex
                      + " name: "
                      + CmaasErrors.message(e),
                  e);
            }
          }
          if (tc.getFunction().getArguments() != null
              && !tc.getFunction().getArguments().isEmpty()) {
            try {
              function.setArguments(
                  ContentCrypto.decryptContent(tc.getFunction().getArguments(), sessionKey));
            } catch (ApiStatusException e) {
              throw CmaasErrors.of(
                  "failed to decrypt choice "
                      + choice.getIndex()
                      + " tool_call "
                      + toolCallIndex
                      + " arguments: "
                      + CmaasErrors.message(e),
                  e);
            }
          }
        }
        if (isEmpty(function.getName()) && isEmpty(function.getArguments())) {
          continue;
        }
        toolCall.setFunction(function);
        toolCallDeltas.add(toolCall);
      }
      if (!toolCallDeltas.isEmpty()) {
        chunk.setToolCalls(toolCallDeltas);
      }
    }
    return chunk;
  }

  static JsonElement decryptLogprobs(JsonElement raw, byte[] sessionKey) {
    if (raw == null) {
      return null;
    }
    if (raw.isJsonNull()) {
      return JsonNull.INSTANCE;
    }
    if (!(raw.isJsonPrimitive() && raw.getAsJsonPrimitive().isString())) {
      throw CmaasErrors.of("logprobs must be encrypted string or null");
    }
    String decrypted = ContentCrypto.decryptContent(raw.getAsString(), sessionKey);
    if (!Json.isValid(decrypted)) {
      throw CmaasErrors.of("decrypted logprobs is not valid JSON");
    }
    try {
      return Json.readTree(decrypted);
    } catch (RuntimeException e) {
      throw CmaasErrors.of("decrypted logprobs is not valid JSON");
    }
  }

  static JsonElement decryptMatchedStop(JsonElement raw, byte[] sessionKey) {
    if (raw == null) {
      return null;
    }
    if (raw.isJsonNull()) {
      return JsonNull.INSTANCE;
    }
    if (raw.isJsonPrimitive() && raw.getAsJsonPrimitive().isString()) {
      String decrypted = ContentCrypto.decryptContent(raw.getAsString(), sessionKey);
      return new JsonPrimitive(decrypted);
    }
    return raw.deepCopy();
  }

  /** Deep-copies a request for the streaming retry path (retries must replay identical bytes). */
  static ChatCompletionRequest cloneRequest(ChatCompletionRequest req) {
    ChatCompletionRequest snapshot = new ChatCompletionRequest();
    snapshot.setRequestId(req.getRequestId());
    snapshot.setStream(req.isStream());
    snapshot.setTemperature(req.getTemperature());
    snapshot.setTopP(req.getTopP());
    snapshot.setTopK(req.getTopK());
    snapshot.setMaxTokens(req.getMaxTokens());
    snapshot.setFrequencyPenalty(req.getFrequencyPenalty());
    snapshot.setPresencePenalty(req.getPresencePenalty());
    snapshot.setRepetitionPenalty(req.getRepetitionPenalty());
    snapshot.setThinkingTokenBudget(req.getThinkingTokenBudget());
    snapshot.setReasoningEffort(req.getReasoningEffort());
    snapshot.setLogprobs(req.getLogprobs());
    snapshot.setTopLogprobs(req.getTopLogprobs());
    snapshot.setN(req.getN());
    snapshot.setSeed(req.getSeed());
    snapshot.setStop(req.getStop() == null ? null : new ArrayList<>(req.getStop()));
    snapshot.setStopTokenIds(
        req.getStopTokenIds() == null ? null : new ArrayList<>(req.getStopTokenIds()));
    snapshot.setResponseFormat(
        req.getResponseFormat() == null ? null : req.getResponseFormat().deepCopy());
    snapshot.setToolChoice(req.getToolChoice() == null ? null : req.getToolChoice().deepCopy());
    snapshot.setParallelToolCalls(req.getParallelToolCalls());
    if (req.getStreamOptions() != null) {
      snapshot.setStreamOptions(
          ChatCompletionStreamOptions.builder()
              .includeUsage(req.getStreamOptions().getIncludeUsage())
              .build());
    }
    snapshot.setMessages(cloneMessages(req.getMessages()));
    snapshot.setTools(cloneTools(req.getTools()));
    snapshot.setChatTemplateKwargs(cloneJsonMap(req.getChatTemplateKwargs()));
    snapshot.setAdditionalProperties(cloneJsonMap(req.getAdditionalProperties()));
    return snapshot;
  }

  private static List<ToolFunction> cloneTools(List<ToolFunction> tools) {
    if (tools == null) {
      return null;
    }
    List<ToolFunction> clone = new ArrayList<>();
    for (ToolFunction tool : tools) {
      // Typed fields keep Gson's binding; only the schema tree is deep-copied, because binding it
      // through an untyped map re-encodes every integer as a float and so changes the encrypted
      // bytes a stream retry has to replay.
      ToolFunction copy = Json.gson().fromJson(Json.gson().toJsonTree(tool), ToolFunction.class);
      if (tool.getFunction() != null
          && tool.getFunction().getParameters() != null
          && copy.getFunction() != null) {
        copy.getFunction().setParameters(tool.getFunction().getParameters().deepCopy());
      }
      clone.add(copy);
    }
    return clone;
  }

  private static Map<String, Object> cloneJsonMap(Map<String, Object> value) {
    if (value == null) {
      return null;
    }
    return Json.toMap(value);
  }

  private static List<Message> cloneMessages(List<Message> messages) {
    if (messages == null) {
      return null;
    }
    List<Message> clone = new ArrayList<>();
    for (Message message : messages) {
      Message copy = new Message();
      copy.setRole(message.getRole());
      copy.setContent(message.getContent());
      copy.setReasoningContent(message.getReasoningContent());
      copy.setToolCallId(message.getToolCallId());
      if (message.getContents() != null) {
        List<MessageContentBase> parts = new ArrayList<>();
        for (MessageContentBase part : message.getContents()) {
          parts.add(Json.gson().fromJson(Json.gson().toJsonTree(part), part.getClass()));
        }
        copy.setContents(parts);
      }
      if (message.getToolCalls() != null) {
        List<ToolCallFunction> calls = new ArrayList<>();
        for (ToolCallFunction call : message.getToolCalls()) {
          calls.add(Json.gson().fromJson(Json.gson().toJsonTree(call), call.getClass()));
        }
        copy.setToolCalls(calls);
      }
      clone.add(copy);
    }
    return clone;
  }
}
