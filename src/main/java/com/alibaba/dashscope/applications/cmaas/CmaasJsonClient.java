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
import com.alibaba.dashscope.applications.cmaas.model.ToolFunction;
import com.alibaba.dashscope.applications.cmaas.utils.Json;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.reactivex.BackpressureStrategy;
import io.reactivex.Flowable;
import java.io.BufferedReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.Headers;

/**
 * A minimal JSON-in / JSON-out client for CMaaS confidential inference.
 *
 * <p>The caller supplies the plaintext DashScope gateway envelope as JSON ({@code {"model": ...,
 * "input": {"messages": [...]}, "parameters": {...}}}), and receives the decrypted gateway response
 * as JSON — for both non-streaming (one JSON in, one JSON out) and streaming (JSON in, an {@link
 * Flowable} of decrypted JSON chunk frames).
 *
 * <p>Under the hood it reuses the full {@link SessionManager} (affinity, singleflight negotiation,
 * LRU/TTL pools, attestation verification) and {@link Inference}/{@link ContentCrypto} for AES-GCM
 * encryption/decryption, exactly the same body-level logic the {@link CmaasInterceptor} uses.
 *
 * <p>Package-private on purpose: raw-envelope passthrough is an integration detail consumed by
 * {@link CmaasProtocolProxy} (the public multi-format raw client), not a user-facing entry point.
 */
final class CmaasJsonClient implements AutoCloseable {

  private final SessionManager manager;

  /** View over the given client's session engine; the {@link Client} owns the lifecycle. */
  CmaasJsonClient(Client client) {
    if (client == null) {
      throw new ValidationException("client is required");
    }
    this.manager = client.manager();
  }

  SessionManager sessionManager() {
    return manager;
  }

  @Override
  public void close() {
    // View over the client's engine: nothing to close here.
  }

  /**
   * Non-streaming inference. Accepts the plaintext gateway envelope JSON and returns the decrypted
   * gateway response JSON ({@code {"request_id": ..., "output": {...}, "usage": {...}}}).
   *
   * @param jsonRequest plaintext DashScope gateway envelope, e.g. {@code {"model":"qwen-...",
   *     "input":{"messages":[{"role":"user","content":"hi"}]}}}
   */
  public String chat(String jsonRequest) {
    return chat(jsonRequest, null);
  }

  /**
   * Same as {@link #chat(String)}, with caller-supplied headers feeding session affinity (e.g.
   * {@code X-Claude-Code-Session-Id} from an upstream request). The headers steer session selection
   * only; they are not forwarded on the wire.
   */
  public String chat(String jsonRequest, Headers headers) {
    return chatWithRecovery(jsonRequest, headers);
  }

  private String chatWithRecovery(String jsonRequest, Headers headers) {
    Envelope env = parseEnvelope(jsonRequest);
    SessionManager.RequestReport report = manager.new RequestReport(env.model, env.messages);
    SessionManager.SessionHolder holder = null;
    try {
      holder = manager.acquire(env.model, headers, env.messages, env.tools);
      int recovery = 0;
      while (true) {
        SessionManager.Session session = holder.session();
        report.session(session);
        HttpGateway.GatewayHttpRequest req =
            buildEncryptedRequest(env.envelope, session, holder.endpoint());
        HttpGateway.GatewayHttpResponse resp;
        try {
          resp =
              HttpGateway.post(
                  manager.gatewayBase(),
                  holder.endpoint(),
                  manager.apiKey(),
                  session.id,
                  manager.gatewayExtraHeaders(),
                  req);
        } catch (RuntimeException e) {
          Throwable decrypted = HttpGateway.decryptGatewayError(e, session.key);
          if (CmaasErrors.isRecoverableSessionError(decrypted)) {
            if (recovery < manager.maxRetries()) {
              manager.refresh(holder, session, recovery);
              recovery++;
              continue;
            }
            // Budget exhausted: drop the bad session so the next request re-negotiates.
            manager.invalidate(holder, session);
          }
          throw asRuntime(decrypted);
        }
        report.requestId(resp.requestId);
        String result = decryptedResponseJson(resp, session.key);
        report.finish(null);
        return result;
      }
    } catch (RuntimeException e) {
      report.finish(e);
      throw e;
    } finally {
      manager.release(holder);
    }
  }

  /**
   * Streaming inference. Accepts the plaintext gateway envelope JSON and emits each decrypted SSE
   * chunk frame as a JSON string, completing on {@code [DONE]}.
   */
  public Flowable<String> stream(String jsonRequest) {
    return stream(jsonRequest, null);
  }

  /** Same as {@link #stream(String)}, with caller-supplied headers feeding session affinity. */
  public Flowable<String> stream(String jsonRequest, Headers headers) {
    return Flowable.create(
        emitter -> {
          AtomicReference<HttpGateway.StreamResponse> activeStream = new AtomicReference<>();
          emitter.setCancellable(() -> closeAndDeregister(activeStream));
          if (emitter.isCancelled()) {
            return;
          }

          Envelope env = parseEnvelope(jsonRequest);
          // The gateway selects SSE from the `stream` parameter (the SSE request headers alone are
          // not enough); the typed path serializes ChatCompletionRequest.stream, so the
          // raw-envelope
          // path must set it explicitly. Idempotent under recovery because encryptEnvelope copies.
          forceStreamingParameters(env.envelope);
          SessionManager.RequestReport report = manager.new RequestReport(env.model, env.messages);
          SessionManager.SessionHolder holder = null;
          try {
            holder = manager.acquire(env.model, headers, env.messages, env.tools);
            int recovery = 0;
            boolean delivered = false;
            while (!emitter.isCancelled()) {
              SessionManager.Session session = holder.session();
              report.session(session);
              HttpGateway.StreamResponse stream;
              try {
                HttpGateway.GatewayHttpRequest req =
                    buildEncryptedRequest(env.envelope, session, holder.endpoint());
                stream =
                    HttpGateway.openStream(
                        manager.gatewayBase(),
                        holder.endpoint(),
                        manager.apiKey(),
                        session.id,
                        manager.gatewayExtraHeaders(),
                        req);
                report.requestId(HttpGateway.gatewayRequestId("", stream.headers()));
                manager.registerStream(stream);
                activeStream.set(stream);
                if (emitter.isCancelled()) {
                  return;
                }
              } catch (RuntimeException e) {
                Throwable decrypted = HttpGateway.decryptGatewayError(e, session.key);
                if (CmaasErrors.isRecoverableSessionError(decrypted)
                    && recovery < manager.maxRetries()) {
                  manager.refresh(holder, session, recovery);
                  recovery++;
                  continue;
                }
                if (CmaasErrors.isRecoverableSessionError(decrypted)) {
                  manager.invalidate(holder, session);
                }
                if (!emitter.isCancelled()) {
                  report.finish(decrypted);
                  emitter.onError(asRuntime(decrypted));
                }
                return;
              }

              StreamReadResult readResult;
              try {
                readResult = readSse(stream, session.key, emitter, delivered, report);
              } finally {
                activeStream.compareAndSet(stream, null);
                manager.deregisterStream(stream);
                closeStream(stream);
              }
              delivered = readResult.delivered;
              if (emitter.isCancelled()) {
                return;
              }
              if (readResult.error == null) {
                report.finish(null);
                emitter.onComplete();
                return;
              }
              if (readResult.retry && recovery < manager.maxRetries()) {
                manager.refresh(holder, session, recovery);
                recovery++;
                continue;
              }
              if (readResult.retry) {
                manager.invalidate(holder, session);
              }
              report.finish(readResult.error);
              emitter.onError(readResult.error);
              return;
            }
          } catch (Throwable t) {
            report.finish(t);
            if (!emitter.isCancelled()) {
              emitter.onError(asRuntime(t));
            }
          } finally {
            closeAndDeregister(activeStream);
            report.finish(CmaasErrors.of("stream cancelled"));
            manager.release(holder);
          }
        },
        BackpressureStrategy.BUFFER);
  }

  private static final class StreamReadResult {
    final boolean retry;
    final boolean delivered;
    final RuntimeException error;

    StreamReadResult(boolean retry, boolean delivered, RuntimeException error) {
      this.retry = retry;
      this.delivered = delivered;
      this.error = error;
    }
  }

  private StreamReadResult readSse(
      HttpGateway.StreamResponse stream,
      byte[] sessionKey,
      io.reactivex.FlowableEmitter<String> emitter,
      boolean alreadyDelivered,
      SessionManager.RequestReport report) {
    BufferedReader reader = stream.reader();
    int httpStatusCode = stream.response.code();
    String eventType = "";
    int eventStatusCode = 0;
    boolean delivered = alreadyDelivered;
    try {
      while (!emitter.isCancelled()) {
        String line = reader.readLine();
        if (line == null) {
          if (httpStatusCode >= 400) {
            return new StreamReadResult(
                false,
                delivered,
                HttpGateway.gatewayError(
                    httpStatusCode,
                    HttpGateway.STREAM_ENDED_WITHOUT_ERROR_PAYLOAD.getBytes(StandardCharsets.UTF_8),
                    stream.headers()));
          }
          return new StreamReadResult(
              false, delivered, CmaasErrors.of("HTTP stream ended before completion"));
        }
        String trimmed = line.trim();
        if (trimmed.isEmpty()) {
          eventType = "";
          eventStatusCode = 0;
          continue;
        }
        if (trimmed.startsWith("event:")) {
          eventType = trimmed.substring("event:".length()).trim();
          continue;
        }
        if (trimmed.startsWith(":HTTP_STATUS/")) {
          try {
            eventStatusCode = Integer.parseInt(trimmed.substring(":HTTP_STATUS/".length()).trim());
          } catch (NumberFormatException e) {
            return new StreamReadResult(
                false, delivered, CmaasErrors.of("failed to parse HTTP stream status", e));
          }
          continue;
        }
        if (trimmed.startsWith(":") || !trimmed.startsWith("data:")) {
          continue;
        }
        String data = trimmed.substring("data:".length()).trim();
        int statusCode = HttpGateway.streamErrorStatus(eventStatusCode, httpStatusCode);
        if ("error".equals(eventType) || statusCode >= 400) {
          Throwable error = HttpGateway.streamError(statusCode, data, stream.headers(), sessionKey);
          return new StreamReadResult(
              !delivered && CmaasErrors.isRecoverableSessionError(error),
              delivered,
              asRuntime(error));
        }
        if ("[DONE]".equals(data)) {
          return new StreamReadResult(false, delivered, null);
        }
        try {
          JsonElement frameEl = JsonParser.parseString(data);
          if (frameEl == null || !frameEl.isJsonObject()) {
            return new StreamReadResult(
                false, delivered, CmaasErrors.of("HTTP stream event is not a JSON object"));
          }
          JsonObject frame = frameEl.getAsJsonObject();
          report.frame(frame);
          JsonElement output = frame.get("output");
          if (output != null && !output.isJsonNull()) {
            if (!output.isJsonObject()) {
              return new StreamReadResult(
                  false, delivered, CmaasErrors.of("HTTP stream output is not a JSON object"));
            }
            frame.add(
                "output", CmaasInterceptor.decryptOutput(output.getAsJsonObject(), sessionKey));
          }
          emitter.onNext(frame.toString());
          delivered = true;
          if (isFinishFrame(frame)) {
            return new StreamReadResult(false, delivered, null);
          }
        } catch (RuntimeException e) {
          return new StreamReadResult(
              false,
              delivered,
              CmaasErrors.of("failed to process stream frame: " + CmaasErrors.message(e), e));
        }
      }
      return new StreamReadResult(false, delivered, null);
    } catch (java.io.IOException e) {
      if (emitter.isCancelled()) {
        return new StreamReadResult(false, delivered, null);
      }
      return new StreamReadResult(
          false,
          delivered,
          CmaasErrors.of("failed to read HTTP stream response: " + CmaasErrors.message(e), e));
    }
  }

  private static void closeStream(HttpGateway.StreamResponse stream) {
    if (stream == null) {
      return;
    }
    try {
      stream.close();
    } catch (RuntimeException ignored) {
      // best-effort close
    }
  }

  /**
   * Detaches the active stream and clears its open-stream registry entry. A cancel landing between
   * {@code registerStream} and the readSse try/finally returns before the inner deregistration
   * runs, so both the cancel hook and the outer finally must deregister instead of only closing;
   * otherwise the registry entry outlives the connection (slow leak in long-lived proxies).
   */
  private void closeAndDeregister(AtomicReference<HttpGateway.StreamResponse> activeStream) {
    HttpGateway.StreamResponse stream = activeStream.getAndSet(null);
    if (stream != null) {
      manager.deregisterStream(stream);
    }
    closeStream(stream);
  }

  /**
   * Whether the frame's output carries a non-empty finish_reason on every choice — the gateway's
   * terminal stream frame (mirrors {@code Inference.allChoicesFinished} on the typed path).
   */
  private static boolean isFinishFrame(JsonObject frame) {
    JsonElement output = frame.get("output");
    if (output == null || !output.isJsonObject()) {
      return false;
    }
    JsonElement choices = output.getAsJsonObject().get("choices");
    if (choices == null || !choices.isJsonArray() || choices.getAsJsonArray().size() == 0) {
      return false;
    }
    for (JsonElement choiceEl : choices.getAsJsonArray()) {
      if (!choiceEl.isJsonObject()) {
        return false;
      }
      JsonElement finishReason = choiceEl.getAsJsonObject().get("finish_reason");
      if (finishReason == null
          || !finishReason.isJsonPrimitive()
          || finishReason.getAsString().isEmpty()) {
        return false;
      }
    }
    return true;
  }

  // ------------------------------------------------------------------
  // Helpers (shared with CmaasInterceptor)
  // ------------------------------------------------------------------

  static final class Envelope {
    final JsonObject envelope;
    final String model;
    final java.util.List<Message> messages;
    final java.util.List<ToolFunction> tools;

    Envelope(
        JsonObject envelope,
        String model,
        java.util.List<Message> messages,
        java.util.List<ToolFunction> tools) {
      this.envelope = envelope;
      this.model = model;
      this.messages = messages;
      this.tools = tools;
    }
  }

  static Envelope parseEnvelope(String json) {
    JsonObject envelope;
    try {
      JsonElement parsed = JsonParser.parseString(json);
      if (parsed == null || !parsed.isJsonObject()) {
        throw CmaasErrors.of("request is not a JSON object");
      }
      envelope = parsed.getAsJsonObject();
    } catch (RuntimeException e) {
      throw CmaasErrors.of("failed to parse request JSON: " + CmaasErrors.message(e), e);
    }
    JsonObject input = envelope.getAsJsonObject("input");
    if (input == null || !input.has("messages")) {
      throw CmaasErrors.of("request must contain input.messages");
    }
    String model = fieldStr(envelope, "model");
    if (model == null || model.isEmpty()) {
      model = fieldStr(input, "model");
    }
    if (model == null || model.isEmpty()) {
      throw CmaasErrors.of("request must contain a model");
    }
    java.util.List<Message> messages =
        Json.gson()
            .fromJson(
                input.get("messages"),
                new com.google.gson.reflect.TypeToken<java.util.List<Message>>() {}.getType());
    JsonObject params = envelope.getAsJsonObject("parameters");
    java.util.List<ToolFunction> tools =
        params == null
            ? null
            : Json.gson()
                .fromJson(
                    params.get("tools"),
                    new com.google.gson.reflect.TypeToken<
                        java.util.List<ToolFunction>>() {}.getType());
    return new Envelope(envelope, model, messages, tools);
  }

  /**
   * Ensures the envelope's {@code parameters} request a streaming response. Mirrors the typed path,
   * which serializes {@code ChatCompletionRequest.stream=true} and a default {@code
   * stream_options}.
   */
  private static void forceStreamingParameters(JsonObject envelope) {
    JsonObject parameters = envelope.getAsJsonObject("parameters");
    if (parameters == null) {
      parameters = new JsonObject();
      envelope.add("parameters", parameters);
    }
    parameters.addProperty("stream", true);
    JsonElement streamOptions = parameters.get("stream_options");
    if (streamOptions == null || !streamOptions.isJsonObject()) {
      JsonObject options = new JsonObject();
      options.addProperty("include_usage", true);
      parameters.add("stream_options", options);
    }
  }

  private static HttpGateway.GatewayHttpRequest buildEncryptedRequest(
      JsonObject envelope, SessionManager.Session session, String endpoint) {
    JsonObject encrypted = CmaasInterceptor.encryptEnvelope(envelope, session.key, session.keyId);
    HttpGateway.GatewayHttpRequest req = new HttpGateway.GatewayHttpRequest();
    req.task = fieldStr(encrypted, "task");
    req.model = fieldStr(encrypted, "model");
    req.input = Json.toMap(encrypted.getAsJsonObject("input"));
    req.parameters = Json.toMap(encrypted.getAsJsonObject("parameters"));
    return req;
  }

  static String decryptedResponseJson(HttpGateway.GatewayHttpResponse resp, byte[] sessionKey) {
    JsonObject out = new JsonObject();
    if (resp.requestId != null && !resp.requestId.isEmpty()) {
      out.addProperty("request_id", resp.requestId);
    }
    if (resp.output != null && resp.output.isJsonObject()) {
      out.add("output", CmaasInterceptor.decryptOutput(resp.output.getAsJsonObject(), sessionKey));
    }
    if (resp.usage != null) {
      out.add("usage", resp.usage);
    }
    return Json.toJson(out);
  }

  private static String fieldStr(JsonObject obj, String key) {
    JsonElement el = obj.get(key);
    if (el == null || el.isJsonNull() || !el.isJsonPrimitive()) {
      return null;
    }
    return el.getAsString();
  }

  private static RuntimeException asRuntime(Throwable t) {
    return t instanceof RuntimeException
        ? (RuntimeException) t
        : CmaasErrors.of(CmaasErrors.message(t), t);
  }
}
