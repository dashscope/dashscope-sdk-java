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
import com.alibaba.dashscope.applications.cmaas.utils.CmaasProtocol;
import com.alibaba.dashscope.applications.cmaas.utils.Json;
import com.alibaba.dashscope.errors.ApiStatusException;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import io.reactivex.disposables.Disposable;
import io.reactivex.processors.PublishProcessor;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.Headers;
import okio.Buffer;

/**
 * The transport-independent core of the transparent confidential upgrade: envelope encryption,
 * response/SSE-frame decryption, encrypted-error-body handling and the OpenAI/Anthropic error
 * rebuilds. Nothing here touches okhttp3 types — the OkHttp {@link CmaasInterceptor} shell drives
 * the same logic (per envelope, per body byte array, per stream line), so the crypto and protocol
 * translation live in exactly one place.
 */
final class EncryptedInferenceTransformer {

  private EncryptedInferenceTransformer() {}

  // ------------------------------------------------------------------
  // Request upgrade: plaintext envelope -> encrypted envelope
  // ------------------------------------------------------------------

  /**
   * Returns an encrypted copy of the inference envelope, leaving the caller's {@code envelope}
   * untouched. The copy is required for correctness: recovery retries re-encrypt the same plaintext
   * envelope with the fresh session key, so mutating the input would encrypt the previous
   * ciphertext a second time.
   */
  static JsonObject encryptEnvelope(JsonObject envelope, byte[] sessionKey, String sessionKeyId) {
    JsonObject sourceInput = envelope.getAsJsonObject("input");
    if (sourceInput == null) {
      throw new ValidationException("request must contain input");
    }
    JsonElement messagesEl = sourceInput.get("messages");
    if (messagesEl == null || !messagesEl.isJsonArray()) {
      throw new ValidationException("request must contain input.messages array");
    }

    // Build a new envelope from an explicit allowlist. This prevents unknown top-level/input fields
    // from bypassing the confidential-field encryption policy.
    JsonObject encrypted = new JsonObject();
    String model = field(envelope, "model");
    if (model == null || model.isEmpty()) {
      model = field(sourceInput, "model");
    }
    if (model != null && !model.isEmpty()) {
      encrypted.addProperty("model", model);
    }
    JsonElement task = envelope.get("task");
    if (task != null && task.isJsonPrimitive()) {
      encrypted.add("task", task.deepCopy());
    }

    JsonObject input = new JsonObject();
    List<Message> messages =
        Json.gson().fromJson(messagesEl, new TypeToken<List<Message>>() {}.getType());
    List<Message> encryptedMessages = Inference.encryptOutboundMessages(messages, sessionKey);
    input.add("messages", Json.gson().toJsonTree(encryptedMessages));
    input.addProperty("session_key_id", sessionKeyId);
    input.addProperty("action", "inference");
    input.addProperty("protocol_version", CmaasProtocol.CURRENT_PROTOCOL_VERSION);
    encrypted.add("input", input);

    JsonElement parametersElement = envelope.get("parameters");
    if (parametersElement != null && !parametersElement.isJsonNull()) {
      if (!parametersElement.isJsonObject()) {
        throw new ValidationException("parameters must be a JSON object");
      }
      JsonObject params = parametersElement.getAsJsonObject().deepCopy();
      Inference.sanitizeRawParameters(params);
      JsonElement tools = params.get("tools");
      if (tools != null && !tools.isJsonNull()) {
        params.add("tools", CmaasProtocolProxy.normalizeTools(tools));
      }
      JsonElement toolChoice = params.get("tool_choice");
      if (toolChoice != null && !toolChoice.isJsonNull()) {
        params.add("tool_choice", CmaasProtocolProxy.normalizeToolChoice(toolChoice));
      }
      for (String key : Inference.ENCRYPTED_PARAMETER_KEYS) {
        encryptParam(params, key, sessionKey);
      }
      encrypted.add("parameters", params);
    }
    return encrypted;
  }

  private static void encryptParam(JsonObject params, String key, byte[] sessionKey) {
    JsonElement el = params.get(key);
    if (el == null || el.isJsonNull()) {
      return;
    }
    params.addProperty(key, ContentCrypto.encryptContent(el.toString(), sessionKey));
  }

  // ------------------------------------------------------------------
  // Non-streaming response decryption (byte[] level)
  // ------------------------------------------------------------------

  /**
   * Decrypts a successful non-streaming inference body: {@code output} decryption plus the caller's
   * wire-format rebuild (OpenAI / Anthropic / native). Fails closed with an IOException on a broken
   * payload — returning ciphertext after a GCM failure would let callers mistake an unauthenticated
   * payload for a valid response.
   */
  static byte[] decryptInferenceBody(
      byte[] bytes,
      byte[] sessionKey,
      CmaasProtocolProxy.ParsedRequest openAi,
      AnthropicMessages.Parsed anthropic,
      SessionManager.RequestReport report)
      throws IOException {
    try {
      JsonElement parsed = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8));
      if (parsed == null || !parsed.isJsonObject()) {
        throw CmaasErrors.of("CMaaS response is not a JSON object");
      }
      JsonObject resp = parsed.getAsJsonObject();
      if (report != null) report.frame(resp);
      JsonElement output = resp.get("output");
      if (output != null && !output.isJsonNull()) {
        if (!output.isJsonObject()) {
          throw CmaasErrors.of("CMaaS response output is not a JSON object");
        }
        resp.add("output", decryptOutput(output.getAsJsonObject(), sessionKey));
      }
      if (openAi != null) {
        return CmaasProtocolProxy.toCompletion(resp.toString(), openAi)
            .toString()
            .getBytes(StandardCharsets.UTF_8);
      }
      if (anthropic != null) {
        return AnthropicMessages.toMessage(resp, anthropic.model, anthropic.toolChoiceNone)
            .toString()
            .getBytes(StandardCharsets.UTF_8);
      }
      return Json.toJsonBytes(resp);
    } catch (RuntimeException e) {
      throw new IOException("failed to decrypt CMaaS response", e);
    }
  }

  /** Decrypts an inference output object (message for non-stream, delta for stream). */
  static JsonElement decryptOutput(JsonObject output, byte[] sessionKey) {
    InferenceOutput io = Json.gson().fromJson(output, InferenceOutput.class);
    if (io != null && io.getChoices() != null) {
      for (InferenceOutput.InferenceChoice choice : io.getChoices()) {
        if (choice.getMessage() != null) {
          decryptMessage(choice.getMessage(), sessionKey);
        }
        if (choice.getDelta() != null) {
          decryptMessage(choice.getDelta(), sessionKey);
        }
        choice.setLogprobs(Inference.decryptLogprobs(choice.getLogprobs(), sessionKey));
        choice.setMatchedStop(Inference.decryptMatchedStop(choice.getMatchedStop(), sessionKey));
      }
    }
    return Json.gson().toJsonTree(io);
  }

  private static void decryptMessage(ResponseMessage msg, byte[] sessionKey) {
    if (msg.getContent() != null && !msg.getContent().isEmpty()) {
      msg.setContent(ContentCrypto.decryptContent(msg.getContent(), sessionKey));
    }
    if (msg.getReasoningContent() != null && !msg.getReasoningContent().isEmpty()) {
      msg.setReasoningContent(ContentCrypto.decryptContent(msg.getReasoningContent(), sessionKey));
    }
    if (msg.getReasoning() != null && !msg.getReasoning().isEmpty()) {
      msg.setReasoning(ContentCrypto.decryptContent(msg.getReasoning(), sessionKey));
    }
    if (msg.getToolCalls() != null && !msg.getToolCalls().isEmpty()) {
      msg.setToolCalls(Inference.decryptToolCalls(msg.getToolCalls(), sessionKey));
    }
  }

  // ------------------------------------------------------------------
  // Encrypted error bodies
  // ------------------------------------------------------------------

  static byte[] decryptHttpErrorBody(byte[] bytes, byte[] sessionKey) throws IOException {
    try {
      JsonElement parsed =
          JsonParser.parseString(new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
      if (parsed == null || !parsed.isJsonObject()) {
        return bytes;
      }
      JsonObject error = parsed.getAsJsonObject();
      if (!decryptErrorFields(error, sessionKey)) {
        return bytes;
      }
      return Json.toJsonBytes(error);
    } catch (IOException e) {
      throw e;
    } catch (RuntimeException e) {
      // Ordinary non-JSON/non-encrypted gateway errors stay byte-for-byte readable. An encrypted
      // field, however, is handled by decryptErrorFields and fails closed on authentication errors.
      return bytes;
    }
  }

  private static boolean decryptErrorFields(JsonObject object, byte[] sessionKey)
      throws IOException {
    boolean changed = false;
    changed |= decryptPrefixedErrorField(object, "message", sessionKey);
    changed |= decryptPrefixedErrorField(object, "error_message", sessionKey);
    changed |= decryptPrefixedErrorField(object, "status_message", sessionKey);
    JsonElement header = object.get("header");
    if (header != null && header.isJsonObject()) {
      changed |= decryptPrefixedErrorField(header.getAsJsonObject(), "error_message", sessionKey);
      changed |= decryptPrefixedErrorField(header.getAsJsonObject(), "status_message", sessionKey);
    }
    return changed;
  }

  private static boolean decryptPrefixedErrorField(
      JsonObject object, String field, byte[] sessionKey) throws IOException {
    JsonElement value = object.get(field);
    if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
      return false;
    }
    String message = value.getAsString();
    if (!message.startsWith(Inference.ENCRYPTED_BACKEND_ERROR_STATUS_PREFIX)) {
      return false;
    }
    String ciphertext = message.substring(Inference.ENCRYPTED_BACKEND_ERROR_STATUS_PREFIX.length());
    try {
      object.addProperty(field, ContentCrypto.decryptContent(ciphertext, sessionKey));
      return true;
    } catch (RuntimeException e) {
      throw new IOException("failed to decrypt CMaaS error response", e);
    }
  }

  // ------------------------------------------------------------------
  // Wire-format error rebuilds (OpenAI / Anthropic)
  // ------------------------------------------------------------------

  /**
   * OpenAI error envelope with the status-mapped type/code contract (mirrors the proxy error
   * mapping); an explicit gateway code wins over the default.
   */
  static String openAiErrorJson(int status, String code, String message) {
    return openAiErrorJson(status, code, message, null);
  }

  static String openAiErrorJson(int status, String code, String message, String requestId) {
    String type;
    String defaultCode;
    if (status == 401) {
      type = "authentication_error";
      defaultCode = "invalid_api_key";
    } else if (status == 403) {
      type = "permission_error";
      defaultCode = "permission_denied";
    } else if (status == 429) {
      type = "rate_limit_error";
      defaultCode = "rate_limit_exceeded";
    } else if (status >= 400 && status < 500) {
      type = "invalid_request_error";
      defaultCode = "invalid_parameter_error";
    } else {
      type = "api_error";
      defaultCode = "internal_error";
    }
    JsonObject error = new JsonObject();
    error.addProperty("message", message == null || message.isEmpty() ? "request failed" : message);
    error.addProperty("type", type);
    error.add("param", JsonNull.INSTANCE);
    error.addProperty("code", code == null || code.isEmpty() ? defaultCode : code);
    JsonObject body = new JsonObject();
    body.add("error", error);
    String id =
        requestId == null || requestId.isEmpty()
            ? java.util.UUID.randomUUID().toString()
            : requestId;
    body.addProperty("id", "chatcmpl-" + id);
    body.addProperty("request_id", id);
    return body.toString();
  }

  /** Maps a (decrypted) gateway error body to the Anthropic error envelope. */
  static byte[] toAnthropicErrorBody(int status, byte[] body) {
    String code = null;
    String message = null;
    String requestId = null;
    try {
      JsonElement parsed = JsonParser.parseString(new String(body, StandardCharsets.UTF_8));
      if (parsed != null && parsed.isJsonObject()) {
        JsonObject obj = parsed.getAsJsonObject();
        JsonElement codeEl = obj.get("code");
        JsonElement messageEl = obj.get("message");
        JsonElement requestIdEl = obj.get("request_id");
        code = codeEl != null && codeEl.isJsonPrimitive() ? codeEl.getAsString() : null;
        message = messageEl != null && messageEl.isJsonPrimitive() ? messageEl.getAsString() : null;
        requestId =
            requestIdEl != null && requestIdEl.isJsonPrimitive() ? requestIdEl.getAsString() : null;
      }
    } catch (RuntimeException ignored) {
      // fall through to the raw-body message
    }
    if (message == null) {
      message = new String(body, StandardCharsets.UTF_8);
    }
    // Reuse the proxy's gateway-error mapping.
    return AnthropicMessages.errorJson(CmaasErrors.of(status, code, message, requestId), requestId)
        .getBytes(StandardCharsets.UTF_8);
  }

  /** Maps a (decrypted) gateway error body to the OpenAI error envelope. */
  static byte[] toOpenAiErrorBody(int status, byte[] body, String requestId) {
    String code = null;
    String message = null;
    try {
      JsonElement parsed = JsonParser.parseString(new String(body, StandardCharsets.UTF_8));
      if (parsed != null && parsed.isJsonObject()) {
        JsonObject obj = parsed.getAsJsonObject();
        JsonElement codeEl = obj.get("code");
        JsonElement messageEl = obj.get("message");
        JsonElement id = obj.get("request_id");
        if (id != null && id.isJsonPrimitive() && !id.getAsString().isEmpty())
          requestId = id.getAsString();
        code = codeEl != null && codeEl.isJsonPrimitive() ? codeEl.getAsString() : null;
        message = messageEl != null && messageEl.isJsonPrimitive() ? messageEl.getAsString() : null;
      }
    } catch (RuntimeException ignored) {
      // fall through to the raw-body message
    }
    if (message == null) {
      message = new String(body, StandardCharsets.UTF_8);
    }
    return openAiErrorJson(status, code, message, requestId).getBytes(StandardCharsets.UTF_8);
  }

  /**
   * Returns the gateway error carried by a decrypted SSE frame, or null for ordinary content
   * frames. Recognizes both envelope shapes: the WS-bridge {@code header} object (task-failed /
   * non-success status) and the HTTP-mode top-level {@code code}/{@code message} envelope. Shared
   * by the OpenAI and Anthropic paths.
   */
  static ApiStatusException gatewayFrameError(JsonObject frame) {
    JsonElement headerEl = frame.get("header");
    if (headerEl != null && headerEl.isJsonObject()) {
      JsonObject header = headerEl.getAsJsonObject();
      int statusCode =
          header.has("status_code") && header.get("status_code").isJsonPrimitive()
              ? header.get("status_code").getAsInt()
              : 0;
      String errorName =
          header.has("error_name") && header.get("error_name").isJsonPrimitive()
              ? header.get("error_name").getAsString()
              : "";
      String event =
          header.has("event") && header.get("event").isJsonPrimitive()
              ? header.get("event").getAsString()
              : "";
      if (statusCode >= 400 || !errorName.isEmpty() || "task-failed".equals(event)) {
        String message = null;
        for (String key : new String[] {"error_message", "status_message"}) {
          JsonElement v = header.get(key);
          if (v != null && v.isJsonPrimitive() && !v.getAsString().isEmpty()) {
            message = v.getAsString();
            break;
          }
        }
        return CmaasErrors.of(
            statusCode,
            errorName.isEmpty() ? null : errorName,
            message == null ? "request failed" : message,
            field(frame, "request_id"));
      }
    }
    // HTTP-mode error envelope: a top-level code and no output. Ordinary content frames never
    // carry one, and the message field was already decrypted by decryptErrorFields.
    JsonElement outputEl = frame.get("output");
    String code = field(frame, "code");
    if ((outputEl == null || outputEl.isJsonNull()) && code != null && !code.isEmpty()) {
      String message = field(frame, "message");
      int statusCode = Inference.statusCodeForErrorCode(code);
      return CmaasErrors.of(
          statusCode == 0 ? 500 : statusCode,
          code,
          message == null || message.isEmpty() ? "request failed" : message,
          field(frame, "request_id"));
    }
    return null;
  }

  // ------------------------------------------------------------------
  // Streaming: the line-driven decrypt state machine
  // ------------------------------------------------------------------

  /**
   * The line-driven stream decryption state machine behind the SSE transformer: feed one upstream
   * line at a time ({@link #onLine(String)}, then {@link #onEof()} at end of stream) and drain the
   * transformed bytes. The OkHttp okio source wrapper only shuttles lines, which keeps a single
   * copy of the decrypt/translate logic.
   */
  static final class StreamLineDecryptor {

    private final byte[] sessionKey;
    private final CmaasProtocolProxy.ParsedRequest openAi;
    private final CmaasProtocolProxy.OpenAiStreamState openAiState;
    private final AnthropicMessages.Parsed anthropic;
    private final Headers responseHeaders;
    private final SessionManager.RequestReport report;
    // Eager hosts stop at finish frames; passthrough hosts preserve trailing usage/[DONE].
    private final boolean terminateNativeOnFinish;
    // Outer HTTP status of the stream response; 0 when the host does not know it. Some gateways
    // omit the SSE error markers and keep the status only on the response, so every frame of an
    // HTTP >= 400 stream is an error payload (and [DONE] is not a success).
    private final int httpStatusCode;
    private final Buffer pending = new Buffer();

    // Error markers of the SSE frame currently being read: the `event:` name and the
    // `:HTTP_STATUS/` code, reset at blank-line frame boundaries. The HTTP-mode gateway signals
    // stream errors through them (mirrors CmaasJsonClient.readSse), so the translated views must
    // never treat an error-marked data frame as ordinary content.
    private String sseEventType = "";
    private int sseStatusCode = 0;

    // Anthropic mode: decrypted chunk JSONs are pushed into anthropicChunks; the subscription
    // appends translated Anthropic SSE frames (complete "event:/data:" blocks) to pending.
    private final PublishProcessor<String> anthropicChunks;
    private final Disposable anthropicSubscription;
    private final AtomicReference<Throwable> anthropicError = new AtomicReference<>();
    private boolean anthropicTerminated;

    // Business-completion tracking, mirroring the Go SDK rule (client_http.go
    // readHTTPStreamResponse
    // + inference.go allChoicesFinished): a stream ends successfully only after a terminal frame
    // (every choice carries a non-empty finish_reason) or an explicit [DONE]. EOF without either is
    // an incomplete stream (Go returns io.ErrUnexpectedEOF) and must fail rather than synthesize a
    // clean end. openAiTerminated marks the OpenAI view as ended (an error event was emitted, or
    // the
    // incomplete-EOF error event was already written) so EOF never appends a second error.
    // openAiDone marks the OpenAI view as fully ended (terminal frame, [DONE], or error tail
    // delivered): upstream is never read again — Go's readStreamResponse returns the moment
    // termination is confirmed, so a gateway that holds the connection open (or trickles more
    // bytes) after the terminal frame can neither stall the call nor leak post-termination
    // content into it.
    private boolean businessComplete;
    private boolean openAiTerminated;
    private boolean openAiDone;
    /** Native view reached a terminal frame, [DONE], an error or EOF. */
    private boolean nativeTerminated;

    private boolean nativeFrameOpen;
    /** First native gateway or truncated-stream failure; later terminators never overwrite it. */
    private ApiStatusException gatewayError;

    StreamLineDecryptor(
        byte[] sessionKey,
        CmaasProtocolProxy.ParsedRequest openAi,
        AnthropicMessages.Parsed anthropic,
        Headers responseHeaders,
        SessionManager.RequestReport report) {
      this(sessionKey, openAi, anthropic, responseHeaders, report, false, 0);
    }

    StreamLineDecryptor(
        byte[] sessionKey,
        CmaasProtocolProxy.ParsedRequest openAi,
        AnthropicMessages.Parsed anthropic,
        Headers responseHeaders,
        SessionManager.RequestReport report,
        boolean terminateNativeOnFinish) {
      this(sessionKey, openAi, anthropic, responseHeaders, report, terminateNativeOnFinish, 0);
    }

    StreamLineDecryptor(
        byte[] sessionKey,
        CmaasProtocolProxy.ParsedRequest openAi,
        AnthropicMessages.Parsed anthropic,
        Headers responseHeaders,
        SessionManager.RequestReport report,
        boolean terminateNativeOnFinish,
        int httpStatusCode) {
      this.terminateNativeOnFinish = terminateNativeOnFinish;
      this.httpStatusCode = httpStatusCode;
      this.sessionKey = sessionKey;
      this.openAi = openAi;
      this.openAiState = openAi == null ? null : new CmaasProtocolProxy.OpenAiStreamState(openAi);
      this.anthropic = anthropic;
      this.responseHeaders = responseHeaders;
      this.report = report;
      if (anthropic != null) {
        anthropicChunks = PublishProcessor.create();
        anthropicSubscription =
            AnthropicMessages.toEventStream(
                    anthropicChunks,
                    anthropic.model,
                    anthropic.toolChoiceNone,
                    error -> {
                      // Cancelling a PublishProcessor subscription does not stop the HTTP pump.
                      anthropicTerminated = true;
                      businessComplete = false;
                      if (report != null) report.finish(error);
                    })
                .subscribe(frame -> pending.writeUtf8(frame), error -> anthropicError.set(error));
      } else {
        anthropicChunks = null;
        anthropicSubscription = null;
      }
    }

    /** Bytes of transformed output waiting to be drained. */
    long outputSize() {
      return pending.size();
    }

    /** True once the stream terminated (business termination, error tail, marked error, or EOF). */
    boolean isTerminated() {
      return anthropicTerminated || openAiDone || nativeTerminated || gatewayError != null;
    }

    /** The failure that terminated the stream, or null for a clean EOF. */
    Throwable terminalError() {
      Throwable error = anthropicError.get();
      return error != null ? error : gatewayError;
    }

    /** Feeds one upstream line; transformed output (with its {@code \n}) lands in the buffer. */
    void onLine(String line) throws IOException {
      if (isTerminated()) {
        return;
      }
      if (anthropic != null) {
        feedAnthropicLine(line);
        return;
      }
      String transformed = transformLine(line);
      if (transformed == null) {
        return;
      }
      pending.writeUtf8(transformed);
      pending.writeUtf8("\n"); // readUtf8Line() strips the line terminator
      if (openAi == null) {
        nativeFrameOpen = !line.trim().isEmpty();
        if (isTerminated()) {
          // Hosts stop feeding/reading as soon as termination is visible. Complete the final
          // native event here: without this separator EventSource would discard its
          // data/error/[DONE].
          pending.writeUtf8("\n");
          nativeFrameOpen = false;
        }
      }
    }

    /**
     * Upstream EOF. Each view ends successfully only after a confirmed business completion
     * (terminal frame or [DONE]): the OpenAI view surfaces a stream-interrupted error tail in-band
     * (the 200 SSE response is already committed, mirroring the Go openai-proxy's mid-stream error
     * event), the Anthropic view fails instead of synthesizing message_delta/message_stop with
     * stop_reason end_turn, and the native DashScope view exposes the interruption through
     * terminalError so transport consumers cannot silently complete partial output. Every path
     * marks the decryptor terminated so the pump never re-enters this method.
     */
    void onEof() {
      if (isTerminated()) {
        return;
      }
      if (anthropic != null) {
        if (businessComplete) {
          finishAnthropic();
        } else {
          finishAnthropicOnError(streamEndError());
        }
        return;
      }
      if (openAi != null) {
        if (!businessComplete && !openAiTerminated) {
          openAiTerminated = true;
          // A stream cut mid-frame leaves the last event unterminated (data line delivered,
          // blank-line separator never arrived); close it before the error frame so the two
          // never merge into a single two-data-line event a strict SSE parser cannot split.
          // When the previous frame was complete the extra blank line is an SSE no-op.
          pending.writeUtf8("\n");
          // Go openai-proxy parity: an in-band error event is always followed by [DONE].
          pending.writeUtf8("data: " + openAiErrorFrame(streamEndError()) + "\n");
          pending.writeUtf8("\n");
          pending.writeUtf8("data: [DONE]\n\n");
        }
        openAiDone = true;
        return;
      }
      if (!businessComplete) {
        recordNativeError(streamEndError());
      } else if (nativeFrameOpen) {
        // The final finish frame itself may be complete even if EOF replaced its separator.
        pending.writeUtf8("\n");
        nativeFrameOpen = false;
      }
      nativeTerminated = true;
    }

    /** Moves up to {@code byteCount} pending bytes into {@code sink}. */
    long drain(Buffer sink, long byteCount) {
      long n = Math.min(byteCount, pending.size());
      sink.write(pending, n);
      return n;
    }

    /**
     * Drains every pending transformed byte as UTF-8 text. Line-oriented hosts (a gateway callback)
     * use this instead of an okio sink.
     */
    String drainText() {
      return pending.size() == 0 ? "" : pending.readUtf8();
    }

    /** True once a terminal frame or {@code [DONE]} confirmed a clean business completion. */
    boolean isBusinessComplete() {
      return businessComplete;
    }

    private void feedAnthropicLine(String line) throws IOException {
      String trimmed = line.trim();
      if (trackSseMarker(trimmed)) {
        return; // event:/status markers recorded above; blank/comment lines carry no payload
      }
      if (!trimmed.startsWith("data:")) {
        return; // upstream id:/unknown-marker lines carry no CMaaS payload
      }
      String data = trimmed.substring("data:".length()).trim();
      int errorStatusCode = HttpGateway.streamErrorStatus(sseStatusCode, httpStatusCode);
      // HTTP-mode gateway errors arrive as event:error / :HTTP_STATUS frames whose data is the
      // top-level error envelope — or, on an HTTP >= 400 response, as unmarked data frames (and
      // then [DONE] is not a success either). Fail the stream (pre-content) or end it with a
      // terminal Anthropic error event (mid-stream); the frame must never be dropped as "no
      // choices" and completed as an empty success.
      if ("error".equals(sseEventType) || errorStatusCode >= 400) {
        finishAnthropicOnError(sseMarkerError(errorStatusCode, data));
        return;
      }
      if ("[DONE]".equals(data)) {
        businessComplete = true;
        finishAnthropic();
        return;
      }
      JsonObject frame;
      try {
        JsonElement frameEl = JsonParser.parseString(data);
        if (frameEl == null || !frameEl.isJsonObject()) {
          throw CmaasErrors.of("CMaaS SSE data is not a JSON object");
        }
        frame = frameEl.getAsJsonObject();
        decryptErrorFields(frame, sessionKey);
        JsonElement output = frame.get("output");
        if (output != null && !output.isJsonNull()) {
          if (!output.isJsonObject()) {
            throw CmaasErrors.of("CMaaS SSE output is not a JSON object");
          }
          frame.add("output", decryptOutput(output.getAsJsonObject(), sessionKey));
        }
      } catch (RuntimeException e) {
        throw new IOException("failed to decrypt CMaaS SSE frame", e);
      }
      // Gateway error frame: toEventStream turns it into a terminal Anthropic error event when
      // content already flowed; pre-content it fails the stream (fail-closed).
      ApiStatusException gatewayError = gatewayFrameError(frame);
      if (gatewayError != null) {
        finishAnthropicOnError(gatewayError);
        return;
      }
      if (report != null) report.frame(frame);
      boolean terminal = allChoicesFinished(frame);
      anthropicChunks.onNext(frame.toString());
      if (terminal && !anthropicTerminated) {
        // Go parity (readStreamResponse): the terminal frame carries its own usage and ends the
        // read immediately. Deliver the frame, then run the normal completion path — the
        // subscription's onComplete emits message_delta/message_stop with the usage captured from
        // this frame — and stop reading upstream, so a gateway that holds the connection open
        // after finish cannot stall the call or suppress message_stop.
        businessComplete = true;
        finishAnthropic();
      }
    }

    private void finishAnthropic() {
      if (!anthropicTerminated) {
        anthropicTerminated = true;
        anthropicChunks.onComplete();
        // onComplete may synchronously report invalid tool arguments; the first result wins.
        if (report != null) report.finish(null);
        if (anthropicSubscription != null) {
          anthropicSubscription.dispose();
        }
      }
    }

    private void finishAnthropicOnError(ApiStatusException error) {
      if (report != null) report.finish(error);
      if (!anthropicTerminated) {
        anthropicTerminated = true;
        anthropicChunks.onError(error);
        if (anthropicSubscription != null) {
          anthropicSubscription.dispose();
        }
      }
    }

    /**
     * Records the current SSE frame's error markers ({@code event:} name, {@code :HTTP_STATUS/}
     * code); blank lines are frame boundaries and reset them. Returns true when the line was a
     * marker or blank, i.e. anything but a payload-bearing {@code data:} line. Mirrors
     * CmaasJsonClient.readSse so every path recognizes gateway stream errors identically.
     */
    private boolean trackSseMarker(String trimmed) throws IOException {
      if (trimmed.isEmpty()) {
        sseEventType = "";
        sseStatusCode = 0;
        return true;
      }
      if (trimmed.startsWith("event:")) {
        sseEventType = trimmed.substring("event:".length()).trim();
        return true;
      }
      if (trimmed.startsWith(":HTTP_STATUS/")) {
        try {
          sseStatusCode = Integer.parseInt(trimmed.substring(":HTTP_STATUS/".length()).trim());
        } catch (NumberFormatException e) {
          throw new IOException("failed to parse HTTP stream status", e);
        }
        return true;
      }
      return false;
    }

    /**
     * Builds the gateway error carried by an error-marked SSE frame's data payload (top-level
     * {@code code}/{@code message}/{@code request_id} envelope), decrypting an encrypted message
     * field — the same contract as CmaasJsonClient.readSse. {@code statusCode} is the resolved
     * stream error status, so an unmarked error on an HTTP >= 400 response keeps the HTTP status,
     * and {@code [DONE]} becomes a placeholder payload instead of a success.
     */
    private ApiStatusException sseMarkerError(int statusCode, String data) {
      Throwable error = HttpGateway.streamError(statusCode, data, responseHeaders, sessionKey);
      if (error instanceof ApiStatusException) {
        return (ApiStatusException) error;
      }
      return CmaasErrors.of(CmaasErrors.message(error));
    }

    /**
     * The failure for an EOF that arrived before business completion: an HTTP >= 400 response keeps
     * its status (mirrors the Go SDK's status-carrying error), otherwise it is the truncated-stream
     * error.
     */
    private ApiStatusException streamEndError() {
      if (httpStatusCode >= 400) {
        return sseMarkerError(httpStatusCode, HttpGateway.STREAM_ENDED_WITHOUT_ERROR_PAYLOAD);
      }
      return streamInterruptedError();
    }

    private void recordNativeError(ApiStatusException failure) {
      if (gatewayError == null) {
        gatewayError = failure;
        businessComplete = false;
        if (report != null) {
          report.finish(failure);
        }
      }
    }

    private String transformLine(String line) throws IOException {
      String trimmed = line.trim();
      trackSseMarker(trimmed);
      if (!trimmed.startsWith("data:")) {
        // OpenAI streams carry data:-only frames (matching the Go proxy and the OpenAI
        // convention): the native gateway's id:/event:/comment lines must not leak into the
        // translated view. Blank lines stay — they are the SSE frame separators. DashScope mode
        // keeps the native stream verbatim.
        return openAi != null && !trimmed.isEmpty() ? null : line;
      }
      String data = trimmed.substring("data:".length()).trim();
      int errorStatusCode = HttpGateway.streamErrorStatus(sseStatusCode, httpStatusCode);
      // Error frames are recognized by their markers (event:error / :HTTP_STATUS) or by the outer
      // response having status >= 400: some gateways omit the markers entirely and keep the status
      // only on the HTTP response. On an error stream [DONE] is not a success — it resolves to the
      // status error with a placeholder payload (HttpGateway.streamError), matching the Go SDK.
      boolean errorFrame = "error".equals(sseEventType) || errorStatusCode >= 400;
      if (errorFrame) {
        ApiStatusException failure = sseMarkerError(errorStatusCode, data);
        if (openAi != null) {
          openAiTerminated = true;
          openAiDone = true;
          // Go parity: the error event is followed by [DONE] (the trailing "\n" here pairs with
          // the "\n" the caller appends, so the [DONE] frame is complete even if EOF follows
          // directly).
          return "data: " + openAiErrorFrame(failure) + "\n\ndata: [DONE]\n";
        }
        recordNativeError(failure);
      }
      if ("[DONE]".equals(data)) {
        if (errorFrame) {
          return line;
        }
        businessComplete = true;
        if (report != null) report.finish(null);
        if (openAi != null) {
          // Go's readStreamResponse returns on [DONE]: stop reading upstream, and complete the
          // event framing here — the blank-line terminator can no longer arrive from a
          // subsequent upstream line (the caller appends the final "\n").
          openAiDone = true;
          return usageTail() + "data: [DONE]\n";
        }
        nativeTerminated = true;
        return line;
      }
      try {
        JsonElement frameEl;
        try {
          frameEl = JsonParser.parseString(data);
        } catch (JsonParseException e) {
          // On an HTTP >= 400 stream the payload is whatever the gateway sent, not a CMaaS
          // frame: pass it through verbatim so native consumers can read the raw error body.
          if (httpStatusCode >= 400) {
            return line;
          }
          throw e;
        }
        if (frameEl == null || !frameEl.isJsonObject()) {
          if (httpStatusCode >= 400) {
            return line;
          }
          throw CmaasErrors.of("CMaaS SSE data is not a JSON object");
        }
        JsonObject frame = frameEl.getAsJsonObject();
        decryptErrorFields(frame, sessionKey);
        JsonElement output = frame.get("output");
        if (output != null && !output.isJsonNull()) {
          if (!output.isJsonObject()) {
            throw CmaasErrors.of("CMaaS SSE output is not a JSON object");
          }
          frame.add("output", decryptOutput(output.getAsJsonObject(), sessionKey));
        }
        if (openAi != null) {
          String converted = toOpenAiFrame(frame);
          return converted == null ? null : "data: " + converted;
        }
        if (report != null) {
          report.frame(frame);
        }
        if (!errorFrame) {
          ApiStatusException error = gatewayFrameError(frame);
          if (error != null) {
            recordNativeError(error);
          }
        }
        if (!errorFrame && gatewayError == null && allChoicesFinished(frame)) {
          // A native finish frame confirms completion even without [DONE]. Manual hosts also
          // stop here; the interceptor preserves later native usage/[DONE] frames.
          businessComplete = true;
          nativeTerminated = terminateNativeOnFinish;
          if (report != null) {
            report.finish(null);
          }
        }
        if (gatewayError != null) {
          return ("error".equals(sseEventType) ? "" : "event: error\n") + "data: " + frame;
        }
        return "data: " + frame.toString();
      } catch (RuntimeException e) {
        throw new IOException("failed to decrypt CMaaS SSE frame", e);
      }
    }

    /**
     * Rebuilds a decrypted gateway SSE frame as an OpenAI chunk. Error frames (task-failed /
     * non-success status) become an OpenAI error event, matching the proxy's error contract.
     */
    private String toOpenAiFrame(JsonObject frame) {
      ApiStatusException gatewayError = gatewayFrameError(frame);
      if (gatewayError != null) {
        // A gateway error frame is a definitive stream end (Go returns immediately), not a
        // truncation: mark terminated so EOF never appends a second, stream-interrupted error.
        // Go parity: the error event is followed by [DONE] (see transformLine), and reading
        // stops — later upstream frames are never delivered.
        openAiTerminated = true;
        openAiDone = true;
        return openAiErrorFrame(gatewayError) + "\n\ndata: [DONE]\n";
      }
      if (report != null) report.frame(frame);
      boolean terminal = allChoicesFinished(frame);
      JsonObject converted = openAiState.chunk(frame.toString());
      String chunk = converted.toString();
      if (terminal) {
        // Go parity (readStreamResponse + openai-proxy): the terminal frame carries its own
        // usage, ends the read immediately, and the proxy owns the closing [DONE] — so append it
        // here exactly once and stop; a later upstream [DONE] is never read, and a gateway that
        // holds the connection open after finish cannot stall the call.
        businessComplete = true;
        if (report != null) report.finish(null);
        openAiDone = true;
        return chunk + "\n\n" + usageTail() + "data: [DONE]\n";
      }
      return converted.getAsJsonArray("choices").size() == 0 ? null : chunk;
    }

    private String usageTail() {
      JsonObject usage = openAiState.finishUsage();
      return usage == null ? "" : "data: " + usage + "\n\n";
    }

    private String openAiErrorFrame(ApiStatusException gatewayError) {
      if (report != null) report.finish(gatewayError);
      Integer statusCode = gatewayError.getStatusCode();
      return openAiErrorJson(
          statusCode == null ? 0 : statusCode,
          gatewayError.getCode(),
          gatewayError.getMessage(),
          CmaasErrors.requestIdFrom(gatewayError));
    }
  }

  /**
   * Go: inference.go allChoicesFinished — a decrypted gateway frame is a terminal frame when it
   * carries a non-empty choices list and every choice has a non-empty {@code finish_reason}. An
   * empty choices list (e.g. the include_usage final usage-only frame) is not terminal.
   */
  private static boolean allChoicesFinished(JsonObject frame) {
    JsonObject output = frame.getAsJsonObject("output");
    if (output == null || !output.has("choices") || !output.get("choices").isJsonArray()) {
      return false;
    }
    com.google.gson.JsonArray choices = output.getAsJsonArray("choices");
    if (choices.size() == 0) {
      return false;
    }
    for (com.google.gson.JsonElement element : choices) {
      if (!element.isJsonObject()) {
        return false;
      }
      com.google.gson.JsonElement finishReason = element.getAsJsonObject().get("finish_reason");
      if (finishReason == null
          || finishReason.isJsonNull()
          || !finishReason.isJsonPrimitive()
          || finishReason.getAsString().isEmpty()) {
        return false;
      }
    }
    return true;
  }

  /**
   * The stream-interrupted failure for an EOF that arrived before business completion. Mirrors the
   * Go SDK's {@code io.ErrUnexpectedEOF} ("HTTP stream ended before completion"), surfaced through
   * the proxies' non-APIError contract: status 500, type {@code api_error}, code {@code
   * internal_error}.
   */
  private static ApiStatusException streamInterruptedError() {
    return CmaasErrors.of(
        500, "", "inference error: HTTP stream ended before completion: unexpected EOF", "");
  }

  // ------------------------------------------------------------------
  // Helpers
  // ------------------------------------------------------------------

  static String field(JsonObject obj, String key) {
    JsonElement el = obj.get(key);
    if (el == null || el.isJsonNull() || !el.isJsonPrimitive()) {
      return null;
    }
    return el.getAsString();
  }
}
