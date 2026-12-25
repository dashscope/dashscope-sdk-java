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
import com.alibaba.dashscope.errors.ApiStatusException;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import okhttp3.Headers;
import okhttp3.Interceptor;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import okio.BufferedSource;
import okio.ForwardingSource;
import okio.Okio;
import okio.Source;
import okio.Timeout;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * An OkHttp {@link Interceptor} that transparently upgrades a plain gateway request to a CMaaS
 * confidential inference request, so a customer already using OkHttp (e.g. dashscope-sdk-java's
 * {@code Generation}) can adopt confidential mode by adding one interceptor to their {@code
 * OkHttpClient}.
 *
 * <p>Under the hood it reuses the full session engine (affinity, singleflight key negotiation,
 * LRU/TTL session pools, attestation verification, session-key caching) and {@link
 * Inference}/{@link ContentCrypto} for AES-GCM body encryption/decryption. The network I/O for the
 * inference call is the caller's own OkHttp {@code chain}; negotiation is performed by the
 * SessionManager via its own client (bypassing this interceptor, so no recursion).
 *
 * <p>Three wire formats are supported, selected at creation: {@link #dashScope(Client)} intercepts
 * native DashScope envelopes ({@code input.messages}); {@link #openAiChatCompletion(Client)}
 * intercepts OpenAI Chat Completions requests; {@link #anthropicMessages(Client)} intercepts
 * Anthropic Messages requests — both translate both directions exactly like {@link
 * CmaasProtocolProxy} (client-side validation, response allowlist, usage renames). Requests that do
 * not match the selected format pass through unchanged.
 *
 * <p>{@link #auto(Client)} covers all of them with a single interceptor, resolving the format per
 * request from the request path suffix ({@code /v1/chat/completions} for OpenAI, {@code
 * /v1/messages} for Anthropic, {@code /generation} for the native DashScope envelope). A JSON-body
 * request whose path matches none of them is rejected fail-closed with a {@link
 * ValidationException} rather than forwarded in plaintext. It is meant for a gateway that forwards
 * every protocol through one {@code OkHttpClient} and so cannot bind one interceptor per format up
 * front.
 *
 * <p>Fail-closed routing: once a request matches the selected format, the encrypted envelope is
 * always sent to the session's CMaaS gateway URL ({@code Options.endpoint} + model route) with the
 * {@code Options.apiKey} Authorization header — the caller's original request URL is rewritten,
 * never trusted. A one-time WARN is logged when the caller's URL differed.
 */
public final class CmaasInterceptor implements Interceptor, AutoCloseable {

  private static final Logger LOG = LoggerFactory.getLogger(CmaasInterceptor.class);

  /** Wire format spoken by the caller's requests; selects the request/response translation. */
  public enum WireFormat {
    /** Native DashScope gateway envelope ({@code {"model":..., "input":{"messages":[...]}}). */
    DASHSCOPE,
    /** OpenAI Chat Completions ({@code {"model":..., "messages":[...]}}), translated both ways. */
    OPENAI_CHAT_COMPLETION,
    /** Anthropic Messages ({@code {"model":..., "max_tokens":..., "messages":[...]}}). */
    ANTHROPIC_MESSAGES,
    /**
     * Protocol-agnostic: the format is resolved per request from the request path suffix, so a
     * single interceptor (and therefore a single {@code OkHttpClient}) can serve OpenAI, Anthropic
     * and native DashScope callers at once; a JSON-body request whose path matches no supported
     * suffix is rejected with a {@link ValidationException}. See {@link
     * CmaasInterceptor#auto(Client)}.
     */
    AUTO
  }

  private static final MediaType JSON_MEDIA = MediaType.get("application/json; charset=utf-8");

  /**
   * Path suffix identifying an Anthropic Messages request ({@code POST /v1/messages}). The version
   * segment is part of the match on purpose: a bare {@code /messages} also matches unrelated routes
   * (the DashScope Assistants API posts to {@code /api/v1/threads/<id>/messages}), and a future
   * {@code /v2/messages} is not guaranteed to speak this wire format — both must fail closed rather
   * than be translated as Anthropic v1.
   */
  private static final String ANTHROPIC_PATH_SUFFIX = "/v1/messages";

  /** Path suffix identifying an OpenAI Chat Completions request. */
  private static final String OPENAI_PATH_SUFFIX = "/v1/chat/completions";

  /**
   * Path suffix identifying a native DashScope gateway request: its inference routes are {@code
   * /api/v1/services/aigc/<task>/generation} (see {@link ModelRoute#httpEndpointForRoute}).
   */
  private static final String DASHSCOPE_PATH_SUFFIX = "/generation";

  private final SessionManager manager;
  private final WireFormat wireFormat;

  /**
   * Creates a DashScope-envelope interceptor sharing the given client's session engine (session
   * pools, attestation caches, transparency reporting). The interceptor does not own the engine:
   * {@link #close()} is a no-op here — close the {@link Client} instead.
   */
  public CmaasInterceptor(Client client) {
    this(client, WireFormat.DASHSCOPE);
  }

  private CmaasInterceptor(Client client, WireFormat wireFormat) {
    if (client == null) {
      throw new ValidationException("client is required");
    }
    this.manager = client.manager();
    this.wireFormat = wireFormat;
  }

  /** Creates an interceptor for native DashScope gateway envelopes ({@code input.messages}). */
  public static CmaasInterceptor dashScope(Client client) {
    return new CmaasInterceptor(client, WireFormat.DASHSCOPE);
  }

  /**
   * Creates an interceptor for OpenAI Chat Completions requests ({@code model} + {@code messages}).
   * Requests are validated/normalized/encrypted; responses (JSON and SSE streams) are decrypted and
   * rebuilt as OpenAI objects, matching {@link CmaasProtocolProxy}. Requests failing client-side
   * validation short-circuit to a synthetic 400 OpenAI error response (plaintext never leaves the
   * process); requests without the OpenAI shape pass through untouched.
   */
  public static CmaasInterceptor openAiChatCompletion(Client client) {
    return new CmaasInterceptor(client, WireFormat.OPENAI_CHAT_COMPLETION);
  }

  /**
   * Creates an interceptor for Anthropic Messages requests ({@code model} + {@code max_tokens} +
   * {@code messages}). Requests are validated/translated/encrypted exactly like {@link
   * CmaasProtocolProxy#anthropicMessages}; responses (JSON and SSE streams) are decrypted and
   * rebuilt as Anthropic objects ({@code message} / {@code message_start}-style events). Requests
   * failing client-side validation short-circuit to a synthetic 400 Anthropic error response;
   * requests without the Anthropic shape pass through untouched.
   */
  public static CmaasInterceptor anthropicMessages(Client client) {
    return new CmaasInterceptor(client, WireFormat.ANTHROPIC_MESSAGES);
  }

  /**
   * Creates a protocol-agnostic interceptor that resolves the wire format per request from the
   * request path, so a gateway that forwards every protocol through one {@code OkHttpClient} needs
   * only this single interceptor:
   *
   * <ul>
   *   <li>path ending in {@code /v1/messages} — Anthropic Messages;
   *   <li>path ending in {@code /v1/chat/completions} — OpenAI Chat Completions;
   *   <li>path ending in {@code /generation} — the native DashScope envelope (its inference routes
   *       are {@code /api/v1/services/aigc/<task>/generation});
   *   <li>any other path carrying a JSON body — rejected fail-closed with a {@link
   *       ValidationException} instead of being forwarded in plaintext over an unknown protocol.
   * </ul>
   *
   * <p>Requests without a JSON object body (health checks, GETs, non-JSON payloads) are not
   * inference requests and still pass through untouched.
   *
   * <p>The resolved format drives exactly the same validation, fail-closed synthetic 400s and
   * response rebuilding as the format-specific factories above. The path is used for protocol
   * selection only: the outgoing request is still rewritten to the session's CMaaS endpoint.
   */
  public static CmaasInterceptor auto(Client client) {
    return new CmaasInterceptor(client, WireFormat.AUTO);
  }

  /**
   * Resolves the wire format for a single request in {@link WireFormat#AUTO} mode from the caller's
   * original path, which is why it must run before the request is rewritten to the CMaaS session
   * endpoint. Trailing slashes are ignored; OpenAI's Responses API ({@code /responses}) plugs in
   * here once its translation layer lands.
   *
   * @throws ValidationException if the path ends in none of the supported suffixes — the protocol
   *     is unknown, so the request must not be forwarded in plaintext (fail-closed).
   */
  static WireFormat detectWireFormat(String path) {
    String normalized = path == null ? "" : path;
    while (normalized.endsWith("/")) {
      normalized = normalized.substring(0, normalized.length() - 1);
    }
    if (normalized.endsWith(ANTHROPIC_PATH_SUFFIX)) {
      return WireFormat.ANTHROPIC_MESSAGES;
    }
    if (normalized.endsWith(OPENAI_PATH_SUFFIX)) {
      return WireFormat.OPENAI_CHAT_COMPLETION;
    }
    if (normalized.endsWith(DASHSCOPE_PATH_SUFFIX)) {
      return WireFormat.DASHSCOPE;
    }
    throw new ValidationException(
        "request path ["
            + normalized
            + "] identifies no supported protocol; expected a path ending in "
            + OPENAI_PATH_SUFFIX
            + " (OpenAI Chat Completions), "
            + ANTHROPIC_PATH_SUFFIX
            + " (Anthropic Messages) or "
            + DASHSCOPE_PATH_SUFFIX
            + " (native DashScope)");
  }

  @Override
  public void close() {
    // View over the client's engine: nothing to close here.
  }

  private final java.util.concurrent.atomic.AtomicBoolean urlMismatchWarned =
      new java.util.concurrent.atomic.AtomicBoolean();

  /** Logs once when the caller's URL is not the CMaaS endpoint the session will actually use. */
  private void warnOnceOnUrlMismatch(Request original, SessionManager.SessionHolder holder) {
    String target = holder.endpoint();
    String actual = original.url().toString();
    if (target.equals(actual) || !urlMismatchWarned.compareAndSet(false, true)) {
      return;
    }
    LOG.warn(
        "[cmaas] request URL ["
            + actual
            + "] rewritten to the CMaaS session endpoint ["
            + target
            + "]; point your OkHttp requests at the CMaaS endpoint to silence this warning"
            + " (further mismatches are not logged).");
  }

  @Override
  public Response intercept(Chain chain) throws IOException {
    Request request = chain.request();
    RequestBody body = request.body();
    if (body == null) {
      return chain.proceed(request);
    }
    MediaType contentType = body.contentType();
    if (contentType != null
        && !"json".equals(contentType.subtype())
        && !contentType.subtype().endsWith("+json")) {
      // Uploads and other non-JSON traffic must keep their original streaming body.
      if (wireFormat == WireFormat.AUTO) {
        WireFormat format;
        try {
          format = detectWireFormat(request.url().encodedPath());
        } catch (ValidationException unmatched) {
          return chain.proceed(request);
        }
        ValidationException e = new ValidationException("request body must be a JSON object");
        if (format == WireFormat.OPENAI_CHAT_COMPLETION) {
          return syntheticValidationError(request, e);
        }
        if (format == WireFormat.ANTHROPIC_MESSAGES) {
          return syntheticAnthropicError(request, e);
        }
        throw e;
      }
      return chain.proceed(request);
    }
    if (body.isDuplex()) {
      // A duplex JSON body cannot be inspected before the network exchange starts.
      throw new ValidationException(
          "duplex JSON request bodies are not supported for confidential inference");
    }
    byte[] bodyBytes = readRequestBody(body);
    // Inspection can consume a one-shot body. Every pass-through branch below must replay
    // these exact bytes instead of asking the original body to write a second time.
    request =
        request
            .newBuilder()
            .method(request.method(), RequestBody.create(bodyBytes, contentType))
            .build();
    if (bodyBytes.length == 0) {
      return chain.proceed(request);
    }
    JsonElement parsed = null;
    try {
      parsed = JsonParser.parseString(new String(bodyBytes, StandardCharsets.UTF_8));
    } catch (RuntimeException ignored) {
      // Not parseable JSON: on an AUTO-matched inference route this fails closed below (the Go
      // proxies answer 400 for any non-JSON body on their routes); everywhere else the body is
      // not inference traffic and passes through.
    }
    JsonObject envelope = parsed != null && parsed.isJsonObject() ? parsed.getAsJsonObject() : null;
    // AUTO mode: resolve this request's format from the caller's original path, so one interceptor
    // can serve every protocol a gateway forwards. This must happen before the request is rewritten
    // to the CMaaS session endpoint, which no longer carries the protocol suffix. Resolution runs
    // before the body is trusted: once the path matches a known inference route, the request can
    // only end up encrypted-and-forwarded or answered with a synthetic 400 — never forwarded in
    // plaintext, mirroring the Go proxies that serve fixed routes and reject malformed bodies on
    // them. An unrecognized path fails closed (ValidationException) for JSON-object bodies instead
    // of forwarding them in plaintext; a body that is not a JSON object is not inference traffic
    // and still passes through.
    WireFormat format = wireFormat;
    boolean autoMatched = false;
    if (wireFormat == WireFormat.AUTO) {
      try {
        format = detectWireFormat(request.url().encodedPath());
        autoMatched = true;
      } catch (ValidationException e) {
        if (envelope == null) {
          return chain.proceed(request);
        }
        throw e;
      }
      if (envelope == null) {
        ValidationException e = new ValidationException("request body must be a JSON object");
        if (format == WireFormat.OPENAI_CHAT_COMPLETION) {
          return syntheticValidationError(request, e);
        }
        if (format == WireFormat.ANTHROPIC_MESSAGES) {
          return syntheticAnthropicError(request, e);
        }
        throw e;
      }
    } else if (envelope == null) {
      return chain.proceed(request);
    }
    // OpenAI mode: the body is an OpenAI Chat Completions request; convert it to the gateway
    // envelope first. In explicit mode a body that is not an OpenAI inference request passes
    // through untouched (the documented contract). In AUTO mode the path already committed this
    // request to the OpenAI route, so the body always goes through conversion — unknown top-level
    // fields (e.g. an extra "input") are dropped by the conversion allowlist exactly like the Go
    // proxy strips non-whitelisted fields, and a malformed OpenAI-shaped body short-circuits to a
    // synthetic 400 so plaintext never leaves the process over an unintended channel.
    CmaasProtocolProxy.ParsedRequest openAiRequest = null;
    if (format == WireFormat.OPENAI_CHAT_COMPLETION) {
      if (!autoMatched) {
        JsonElement messagesEl = envelope.get("messages");
        if (envelope.has("input") || messagesEl == null || !messagesEl.isJsonArray()) {
          return chain.proceed(request);
        }
      }
      JsonElement streamEl = envelope.get("stream");
      boolean stream = streamEl != null && streamEl.isJsonPrimitive() && streamEl.getAsBoolean();
      try {
        openAiRequest =
            CmaasProtocolProxy.parseRequest(new String(bodyBytes, StandardCharsets.UTF_8), stream);
      } catch (ValidationException e) {
        return syntheticValidationError(request, e);
      }
      envelope = openAiRequest.envelope;
    }
    // Anthropic mode: same fail-closed contract as OpenAI mode. In AUTO mode the matched path
    // commits the request to conversion — the Go anthropic-proxy rejects unknown top-level fields
    // such as "input" with a 400, and AnthropicMessages.toEnvelope mirrors that — and an
    // Anthropic-shaped but invalid request short-circuits to a synthetic 400 Anthropic error
    // instead of leaving the process.
    AnthropicMessages.Parsed anthropicRequest = null;
    if (format == WireFormat.ANTHROPIC_MESSAGES) {
      if (!autoMatched) {
        JsonElement messagesEl = envelope.get("messages");
        if (envelope.has("input") || messagesEl == null || !messagesEl.isJsonArray()) {
          return chain.proceed(request);
        }
      }
      JsonElement streamEl = envelope.get("stream");
      boolean stream = streamEl != null && streamEl.isJsonPrimitive() && streamEl.getAsBoolean();
      try {
        anthropicRequest =
            AnthropicMessages.toEnvelope(new String(bodyBytes, StandardCharsets.UTF_8), stream);
      } catch (ValidationException e) {
        return syntheticAnthropicError(request, e);
      }
      envelope = anthropicRequest.envelope;
    }

    JsonElement inputEl = envelope.get("input");
    JsonObject input = inputEl != null && inputEl.isJsonObject() ? inputEl.getAsJsonObject() : null;
    if (input == null || !input.has("messages")) {
      if (autoMatched) {
        // AUTO resolved this path to the native DashScope envelope route: a JSON body that is not
        // a native inference envelope is a malformed inference request, not non-inference traffic
        // — fail closed instead of forwarding the caller's plaintext.
        throw new ValidationException("request must contain input.messages array");
      }
      // Not an inference request: pass through untouched.
      return chain.proceed(request);
    }
    if (autoMatched && !input.get("messages").isJsonArray()) {
      throw new ValidationException("request must contain input.messages array");
    }
    String model =
        openAiRequest != null
            ? openAiRequest.model
            : anthropicRequest != null
                ? anthropicRequest.model
                : EncryptedInferenceTransformer.field(envelope, "model");
    if (model == null || model.isEmpty()) {
      model = EncryptedInferenceTransformer.field(input, "model");
    }
    if (model == null || model.isEmpty()) {
      if (autoMatched) {
        throw new ValidationException("required model is missing");
      }
      return chain.proceed(request);
    }

    List<Message> messages = parseList(input.get("messages"), Message.class);
    JsonObject parameters = envelope.getAsJsonObject("parameters");
    List<ToolFunction> tools =
        parameters == null ? null : parseList(parameters.get("tools"), ToolFunction.class);
    Headers headers = request.headers();

    SessionManager.RequestReport report = manager.new RequestReport(model, messages);
    ResponseLifetime lifetime = new ResponseLifetime(chain.call(), report);
    SessionManager.SessionHolder holder = null;
    try {
      // Cancel streams even while waiting for their first frame. Ordinary JSON calls retain
      // acquire()'s lifecycle lock and must be allowed to finish during Client.close().
      if (isStreamingEnvelope(envelope)) manager.registerResponse(lifetime);
      holder = manager.acquire(model, headers, messages, tools);
      Response response =
          proceedWithRecovery(
              chain, request, envelope, holder, openAiRequest, anthropicRequest, report);
      return lifetime.attach(response);
    } catch (IOException | RuntimeException e) {
      report.finish(e);
      lifetime.close();
      throw e;
    } finally {
      manager.release(holder);
    }
  }

  /** Owns the response independently of the thread that opened it. */
  private final class ResponseLifetime implements java.io.Closeable {
    private final okhttp3.Call call;
    private final SessionManager.RequestReport report;
    private ResponseBody body;
    private volatile boolean closed;
    private boolean exhausted;

    ResponseLifetime(okhttp3.Call call, SessionManager.RequestReport report) {
      this.call = call;
      this.report = report;
    }

    synchronized Response attach(Response response) throws IOException {
      if (closed) {
        response.close();
        throw new IOException("CMaaS call cancelled");
      }
      body = response.body();
      if (body == null || !isSseResponse(response)) {
        body = null; // The rebuilt non-streaming body belongs to the caller.
        finish(null);
        return response;
      }
      // Also own an unexpected SSE response to a non-stream request before releasing its key.
      // Registration is idempotent for the streaming requests registered before proceed().
      manager.registerResponse(this);
      BufferedSource source =
          Okio.buffer(
              new ForwardingSource(body.source()) {
                @Override
                public long read(Buffer sink, long count) throws IOException {
                  synchronized (ResponseLifetime.this) {
                    if (closed) {
                      if (exhausted) return -1;
                      throw new IOException("CMaaS response closed");
                    }
                    try {
                      long n = super.read(sink, count);
                      if (n == -1) {
                        exhausted = true;
                        finish(null);
                      }
                      return n;
                    } catch (IOException | RuntimeException e) {
                      finish(e);
                      throw e;
                    }
                  }
                }

                @Override
                public void close() throws IOException {
                  ResponseLifetime.this.close();
                }
              });
      return response
          .newBuilder()
          .body(ResponseBody.create(body.contentType(), -1, source))
          .build();
    }

    private synchronized void finish(Throwable error) {
      if (closed) return;
      closed = true;
      try {
        if (body != null) body.close();
      } finally {
        report.finish(error);
        manager.deregisterResponse(this);
      }
    }

    @Override
    public void close() {
      // Cancel before taking the read monitor: socket reads must be woken before we wait.
      if (closed) return;
      call.cancel();
      finish(CmaasErrors.of("stream cancelled"));
    }
  }

  /** Builds a synthetic 400 response carrying an Anthropic-shaped validation error body. */
  private static Response syntheticAnthropicError(Request request, ValidationException error) {
    return new Response.Builder()
        .request(request)
        .protocol(okhttp3.Protocol.HTTP_1_1)
        .code(400)
        .message("Bad Request")
        .body(ResponseBody.create(AnthropicMessages.errorJson(error, null), JSON_MEDIA))
        .build();
  }

  /** Builds a synthetic 400 response carrying an OpenAI-shaped validation error body. */
  private static Response syntheticValidationError(Request request, ValidationException error) {
    String message = error.getMessage() != null ? error.getMessage() : "invalid request";
    return new Response.Builder()
        .request(request)
        .protocol(okhttp3.Protocol.HTTP_1_1)
        .code(400)
        .message("Bad Request")
        .body(
            ResponseBody.create(
                EncryptedInferenceTransformer.openAiErrorJson(400, null, message), JSON_MEDIA))
        .build();
  }

  private Response proceedWithRecovery(
      Chain chain,
      Request original,
      JsonObject envelope,
      SessionManager.SessionHolder holder,
      CmaasProtocolProxy.ParsedRequest openAiRequest,
      AnthropicMessages.Parsed anthropicRequest,
      SessionManager.RequestReport report)
      throws IOException {
    // Streaming calls must ask for usage statistics: Go's performInferenceStream defaults a nil
    // StreamOptions to {IncludeUsage:true} and CmaasJsonClient.forceStreamingParameters does the
    // same for the typed client. Without it, gateways that gate usage on the flag report zero
    // tokens for interceptor calls. Applied to the envelope once, before the retry loop:
    // encryptEnvelope deep-copies per attempt, so renegotiation retries carry the same
    // parameters. Explicit object-valued stream_options keep their semantics (include_usage:false
    // stays false); non-streaming requests are untouched.
    defaultStreamOptions(envelope);
    int recovery = 0;
    while (true) {
      SessionManager.Session session = holder.session();
      report.session(session);
      JsonObject encrypted = encryptEnvelope(envelope, session.key, session.keyId);
      // Fail-closed on misconfiguration: the encrypted envelope always goes to the session's
      // CMaaS gateway URL (Options.endpoint + model route), never to the caller's original URL —
      // a customer pointing their request at the standard compatible-mode endpoint would
      // otherwise send the envelope to a host that cannot serve it (or, on a shape mismatch,
      // pass plaintext through). The CMaaS API key from Options is authoritative for the same
      // reason. (CmaasJsonClient does exactly this; there is no Go interceptor counterpart.)
      warnOnceOnUrlMismatch(original, holder);
      String sdkUserAgent = SdkUserAgent.USER_AGENT;
      Request.Builder encBuilder =
          original
              .newBuilder()
              .url(holder.endpoint())
              .header("Authorization", "Bearer " + manager.apiKey())
              .header(HttpGateway.SESSION_ID_HEADER, session.id == null ? "" : session.id)
              .header(HttpGateway.SDK_USER_AGENT_HEADER, sdkUserAgent)
              .post(RequestBody.create(Json.toJsonBytes(encrypted), JSON_MEDIA));
      if (original.header("User-Agent") == null) {
        encBuilder.header("User-Agent", sdkUserAgent);
      }
      if (isStreamingEnvelope(envelope)) {
        encBuilder.header("Accept", "text/event-stream");
        encBuilder.header("X-DashScope-SSE", "enable");
      }
      HttpGateway.applyExtraHeaders(encBuilder, manager.gatewayExtraHeaders());
      Request encReq = encBuilder.build();
      Response response;
      try {
        response = chain.proceed(encReq);
      } catch (IOException e) {
        // Network failure during open is not a recoverable session error; surface it.
        throw e;
      }

      // Recoverable session error before any data was consumed: refresh + retry.
      ApiStatusException recoveryError = recoverableHttpError(response, session.key);
      if (recoveryError != null) {
        recovery = recoverSession(response, holder, session, recovery, recoveryError);
        continue;
      }
      // SSE-phase recovery: the gateway answers 200 text/event-stream yet can still carry a
      // recoverable session error (422 SessionKeyUnavailable) in its first frame. The HTTP-open
      // check skips status 200, so pre-read and cache the first frame here. If it is a
      // recoverable session error and nothing has been delivered yet, close the response and retry
      // from the same budget the HTTP-open path uses (mirrors CmaasJsonClient.readSse, which the
      // typed/JSON entry already recovers through, and the Go proxies). Any other first frame —
      // content, [DONE], or a non-recoverable error — is preserved verbatim and prepended to the
      // stream handed to decryptResponse, so the caller never loses a byte and delivered output is
      // never transparently replayed.
      if (isSseResponse(response)) {
        SsePeek peek;
        try {
          peek = peekFirstSseFrame(response, session.key);
        } catch (IOException | RuntimeException e) {
          // The peek performs real socket reads (the first frame may never arrive: I/O error,
          // read timeout, call cancellation). The interceptor still owns the response here —
          // unlike the success path where ownership passes to the caller — so it must close it
          // itself, otherwise the OkHttp connection leaks.
          response.close();
          throw e;
        }
        if (peek.recoveryError != null) {
          recovery = recoverSession(response, holder, session, recovery, peek.recoveryError);
          continue;
        }
        response = peek.prependTo(response);
      }
      report.requestId(HttpGateway.gatewayRequestId("", response.headers()));
      return decryptResponse(response, session.key, openAiRequest, anthropicRequest, report);
    }
  }

  /**
   * Closes {@code response} and advances session recovery by one attempt, returning the next
   * recovery count. When the shared retry budget is exhausted the bad session is invalidated (so
   * the next request re-negotiates) and the final gateway error is thrown intact. Both the
   * HTTP-open and SSE-read recovery paths call this so they draw from a single budget rather than
   * maxRetries each.
   */
  private int recoverSession(
      Response response,
      SessionManager.SessionHolder holder,
      SessionManager.Session session,
      int recovery,
      ApiStatusException error)
      throws IOException {
    response.close();
    if (recovery >= manager.maxRetries()) {
      // Budget exhausted: drop the bad session so the next request re-negotiates.
      manager.invalidate(holder, session);
      throw error;
    }
    manager.refresh(holder, session, recovery);
    return recovery + 1;
  }

  /**
   * Defaults {@code parameters.stream_options} to {@code {"include_usage": true}} for streaming
   * envelopes that do not carry an explicit object-valued setting. Mirrors Go's
   * performInferenceStream ({@code StreamOptions == nil -> &StreamOptions{IncludeUsage: true}}) and
   * {@link CmaasJsonClient}'s forceStreamingParameters; envelopes without {@code
   * parameters.stream=true} (non-streaming or native pass-through) are left untouched.
   */
  private static boolean isStreamingEnvelope(JsonObject envelope) {
    JsonObject parameters = envelope.getAsJsonObject("parameters");
    return parameters != null
        && parameters.has("stream")
        && parameters.get("stream").getAsBoolean();
  }

  private static void defaultStreamOptions(JsonObject envelope) {
    JsonElement paramsEl = envelope.get("parameters");
    if (paramsEl == null || !paramsEl.isJsonObject()) {
      return;
    }
    JsonObject parameters = paramsEl.getAsJsonObject();
    JsonElement streamEl = parameters.get("stream");
    if (streamEl == null || !streamEl.isJsonPrimitive() || !streamEl.getAsBoolean()) {
      return;
    }
    JsonElement streamOptions = parameters.get("stream_options");
    if (streamOptions == null || !streamOptions.isJsonObject()) {
      JsonObject options = new JsonObject();
      options.addProperty("include_usage", true);
      parameters.add("stream_options", options);
    }
  }

  /** True if {@code response} is a text/event-stream body that needs SSE-phase recovery probing. */
  private static boolean isSseResponse(Response response) {
    String contentType = response.header("Content-Type");
    return contentType != null && contentType.toLowerCase().startsWith("text/event-stream");
  }

  /**
   * Pre-reads and caches the first SSE frame of {@code response} without losing any bytes, then
   * reports whether that frame is a recoverable session error delivered before any content. When it
   * is not recoverable the cached bytes (plus the untouched remainder of the stream) are handed
   * back through {@link SsePeek#prependTo} so normal data reaches the caller intact. Detection
   * mirrors {@link CmaasJsonClient#readSse}: a frame counts as an error only when marked by {@code
   * event: error} or {@code :HTTP_STATUS/>=400}, and as recoverable only when {@link
   * CmaasErrors#isRecoverableSessionError} agrees. Reading stops at the first data-bearing frame,
   * so a content frame is never consumed past the point of delivery and can never be replayed.
   */
  private SsePeek peekFirstSseFrame(Response response, byte[] sessionKey) throws IOException {
    ResponseBody body = response.body();
    BufferedSource source = body.source();
    Buffer peeked = new Buffer();
    String eventType = "";
    int statusCode = 0;
    boolean sawData = false;
    ApiStatusException recoveryError = null;
    while (true) {
      String line = readLinePreservingBytes(source, peeked);
      if (line == null) {
        break; // EOF before a complete first frame: nothing delivered, not recoverable
      }
      String trimmed = line.trim();
      if (trimmed.isEmpty()) {
        if (sawData) {
          break; // the first data-bearing frame is complete (terminated by a blank line)
        }
        eventType = "";
        statusCode = 0;
        continue;
      }
      if (trimmed.startsWith("event:")) {
        eventType = trimmed.substring("event:".length()).trim();
        continue;
      }
      if (trimmed.startsWith(":HTTP_STATUS/")) {
        try {
          statusCode = Integer.parseInt(trimmed.substring(":HTTP_STATUS/".length()).trim());
        } catch (NumberFormatException e) {
          statusCode = 0;
        }
        continue;
      }
      if (trimmed.startsWith(":") || !trimmed.startsWith("data:")) {
        continue; // comment or unknown field line: part of the frame, not a result
      }
      String data = trimmed.substring("data:".length()).trim();
      sawData = true;
      if ("[DONE]".equals(data)) {
        recoveryError = null; // empty stream: preserve, never retry
      } else if ("error".equals(eventType) || statusCode >= 400) {
        recoveryError = recoverableSseError(statusCode, data, response, sessionKey);
      } else {
        recoveryError = null; // first frame is content: delivered, never replay
      }
      // Keep reading until the blank line that terminates this frame (handled at the loop top).
    }
    return new SsePeek(recoveryError, peeked, source, body.contentType());
  }

  /**
   * Returns the SSE error when its gateway code allows session recovery, or null otherwise.
   * Decryption restores the error detail and preserves the code even when decryption fails.
   */
  private static ApiStatusException recoverableSseError(
      int statusCode, String data, Response response, byte[] sessionKey) {
    try {
      Throwable error =
          HttpGateway.gatewayError(
              statusCode, data.getBytes(StandardCharsets.UTF_8), response.headers());
      error = HttpGateway.decryptGatewayError(error, sessionKey);
      return CmaasErrors.isRecoverableSessionError(error) ? (ApiStatusException) error : null;
    } catch (RuntimeException e) {
      return null;
    }
  }

  /**
   * Reads one line from {@code source}, appending its exact bytes (including the line terminator)
   * to {@code sink} so the pre-read can be replayed verbatim to the caller. Returns the line
   * without its terminator, or {@code null} at EOF. Bytes of a final unterminated line stay in
   * {@code source} and are still delivered through {@link SsePeek#prependTo}.
   */
  private static String readLinePreservingBytes(BufferedSource source, Buffer sink)
      throws IOException {
    long newline = source.indexOf((byte) '\n');
    if (newline < 0) {
      return null; // exhausted: no further complete line
    }
    String raw = source.readUtf8(newline + 1);
    sink.writeUtf8(raw);
    if (raw.endsWith("\r\n")) {
      return raw.substring(0, raw.length() - 2);
    }
    return raw.substring(0, raw.length() - 1);
  }

  /**
   * The outcome of {@link #peekFirstSseFrame}: whether to recover, plus the cached pre-read bytes
   * and the untouched remainder of the stream needed to rebuild the response when not recovering.
   */
  private static final class SsePeek {
    final ApiStatusException recoveryError;
    private final Buffer peeked;
    private final BufferedSource rest;
    private final MediaType contentType;

    SsePeek(
        ApiStatusException recoveryError,
        Buffer peeked,
        BufferedSource rest,
        MediaType contentType) {
      this.recoveryError = recoveryError;
      this.peeked = peeked;
      this.rest = rest;
      this.contentType = contentType;
    }

    /**
     * Rebuilds {@code response} with a body that replays the cached pre-read bytes followed by the
     * untouched remainder of the stream, so the caller receives every original byte exactly once.
     */
    Response prependTo(Response response) {
      ResponseBody body =
          ResponseBody.create(contentType, -1L, Okio.buffer(new PrependedSource(peeked, rest)));
      return response.newBuilder().body(body).build();
    }
  }

  /** Drains {@code prefix} first, then delegates to {@code rest}; replays pre-read SSE bytes. */
  private static final class PrependedSource implements Source {
    private final Buffer prefix;
    private final Source rest;

    PrependedSource(Buffer prefix, Source rest) {
      this.prefix = prefix;
      this.rest = rest;
    }

    @Override
    public long read(Buffer sink, long byteCount) throws IOException {
      if (prefix.size() > 0) {
        return prefix.read(sink, byteCount);
      }
      return rest.read(sink, byteCount);
    }

    @Override
    public Timeout timeout() {
      return rest.timeout();
    }

    @Override
    public void close() throws IOException {
      rest.close();
    }
  }

  /**
   * The transport-independent upgrade core lives in {@link EncryptedInferenceTransformer}; this
   * alias stays because {@link CmaasJsonClient} upgrades envelopes outside the interceptor flow.
   */
  static JsonObject encryptEnvelope(JsonObject envelope, byte[] sessionKey, String sessionKeyId) {
    return EncryptedInferenceTransformer.encryptEnvelope(envelope, sessionKey, sessionKeyId);
  }

  /** Decrypts the response: non-streaming body rewrite or SSE stream transform. */
  static Response decryptResponse(Response response, byte[] sessionKey) throws IOException {
    return decryptResponse(response, sessionKey, null, null, null);
  }

  /**
   * Same as {@link #decryptResponse(Response, byte[])}; when {@code openAi} is non-null the
   * decrypted gateway payloads are additionally rebuilt as OpenAI objects (chat.completion /
   * chat.completion.chunk), mirroring {@link CmaasProtocolProxy}.
   */
  static Response decryptResponse(
      Response response, byte[] sessionKey, CmaasProtocolProxy.ParsedRequest openAi)
      throws IOException {
    return decryptResponse(response, sessionKey, openAi, null, null);
  }

  /**
   * Full form: {@code openAi} rebuilds payloads as OpenAI objects; {@code anthropic} rebuilds them
   * as Anthropic Messages objects ({@code message} / Anthropic SSE events), mirroring {@link
   * CmaasProtocolProxy#anthropicMessages}. At most one of the two is non-null.
   */
  static Response decryptResponse(
      Response response,
      byte[] sessionKey,
      CmaasProtocolProxy.ParsedRequest openAi,
      AnthropicMessages.Parsed anthropic)
      throws IOException {
    return decryptResponse(response, sessionKey, openAi, anthropic, null);
  }

  private static Response decryptResponse(
      Response response,
      byte[] sessionKey,
      CmaasProtocolProxy.ParsedRequest openAi,
      AnthropicMessages.Parsed anthropic,
      SessionManager.RequestReport report)
      throws IOException {
    String contentType = response.header("Content-Type");
    boolean isSse =
        contentType != null && contentType.toLowerCase().startsWith("text/event-stream");
    if (isSse) {
      if (!response.isSuccessful()) {
        ApiStatusException error = readSseHttpError(response, sessionKey);
        Integer statusCode = error.getStatusCode();
        JsonObject body = new JsonObject();
        body.addProperty("code", error.getCode());
        body.addProperty("message", error.getMessage());
        body.addProperty("request_id", error.getRequestId());
        // Rebuilt as a JSON gateway error; the non-streaming path below applies the same
        // OpenAI/Anthropic error shaping and request reporting as any other HTTP error.
        response =
            response
                .newBuilder()
                .code(statusCode == null ? response.code() : statusCode)
                .header("Content-Type", JSON_MEDIA.toString())
                .removeHeader("Content-Length")
                .body(ResponseBody.create(Json.toJsonBytes(body), JSON_MEDIA))
                .build();
      } else {
        ResponseBody transformed =
            transformSse(
                response.body(),
                sessionKey,
                openAi,
                anthropic,
                response.code(),
                response.headers(),
                report);
        return response.newBuilder().body(transformed).build();
      }
    }
    ResponseBody raw = response.body();
    if (raw == null) {
      return response;
    }
    MediaType mediaType = raw.contentType();
    // body.bytes() consumes and closes the original body, so every path below must hand back a
    // response rebuilt from these bytes; returning the original would give the caller a body that
    // reads as "closed".
    byte[] bytes = raw.bytes();
    if (bytes.length == 0) {
      return response.newBuilder().body(ResponseBody.create(bytes, mediaType)).build();
    }
    // Non-success responses are gateway errors rather than encrypted inference payloads. Preserve
    // them verbatim so callers can inspect the original status/body. Successful inference responses
    // must fail closed: returning ciphertext after a GCM authentication/decryption failure hides
    // corruption and lets callers mistake an unauthenticated payload for a valid response.
    if (!response.isSuccessful()) {
      byte[] decryptedError = EncryptedInferenceTransformer.decryptHttpErrorBody(bytes, sessionKey);
      if (report != null)
        report.finish(
            HttpGateway.gatewayError(response.code(), decryptedError, response.headers()));
      if (openAi != null) {
        decryptedError =
            EncryptedInferenceTransformer.toOpenAiErrorBody(
                response.code(),
                decryptedError,
                HttpGateway.gatewayRequestId("", response.headers()));
        mediaType = JSON_MEDIA;
      } else if (anthropic != null) {
        decryptedError =
            EncryptedInferenceTransformer.toAnthropicErrorBody(response.code(), decryptedError);
        mediaType = JSON_MEDIA;
      }
      return response.newBuilder().body(ResponseBody.create(decryptedError, mediaType)).build();
    }
    byte[] decrypted =
        EncryptedInferenceTransformer.decryptInferenceBody(
            bytes, sessionKey, openAi, anthropic, report);
    return response.newBuilder().body(ResponseBody.create(decrypted, JSON_MEDIA)).build();
  }

  private static ApiStatusException readSseHttpError(Response response, byte[] sessionKey)
      throws IOException {
    try (ResponseBody body = response.body()) {
      BufferedSource source = body.source();
      int eventStatusCode = 0;
      String line;
      while ((line = source.readUtf8Line()) != null) {
        String trimmed = line.trim();
        if (trimmed.isEmpty()) {
          eventStatusCode = 0;
        } else if (trimmed.startsWith(":HTTP_STATUS/")) {
          try {
            eventStatusCode = Integer.parseInt(trimmed.substring(":HTTP_STATUS/".length()).trim());
          } catch (NumberFormatException e) {
            throw new IOException("failed to parse HTTP stream status", e);
          }
        } else if (trimmed.startsWith("data:")) {
          return (ApiStatusException)
              HttpGateway.streamError(
                  HttpGateway.streamErrorStatus(eventStatusCode, response.code()),
                  trimmed.substring("data:".length()).trim(),
                  response.headers(),
                  sessionKey);
        }
      }
      return (ApiStatusException)
          HttpGateway.streamError(
              response.code(),
              HttpGateway.STREAM_ENDED_WITHOUT_ERROR_PAYLOAD,
              response.headers(),
              sessionKey);
    }
  }

  /** The transport-independent decryption core lives in {@link EncryptedInferenceTransformer}. */
  static JsonElement decryptOutput(JsonObject output, byte[] sessionKey) {
    return EncryptedInferenceTransformer.decryptOutput(output, sessionKey);
  }

  /** Returns a recoverable HTTP session error, or null, without consuming the body. */
  private ApiStatusException recoverableHttpError(Response response, byte[] sessionKey) {
    int status = response.code();
    if (status == 200) {
      return null;
    }
    try {
      // peekBody does not consume the response body, so a non-recoverable error still reaches
      // decryptResponse (and the caller) intact.
      ResponseBody body = response.peekBody(Long.MAX_VALUE);
      if (body == null) {
        return null;
      }
      byte[] bytes = body.bytes();
      ApiStatusException error = HttpGateway.gatewayError(status, bytes, response.headers());
      return CmaasErrors.isRecoverableSessionError(error)
          ? (ApiStatusException) HttpGateway.decryptGatewayError(error, sessionKey)
          : null;
    } catch (Exception ignored) {
      return null;
    }
  }

  /**
   * Wraps an SSE response body so each {@code data: <json>} frame's {@code output} is decrypted on
   * the fly. Non-data lines (event:, :HTTP_STATUS/, blank, [DONE]) pass through unchanged. The okio
   * source below only shuttles lines; the transformation itself is the shared {@link
   * EncryptedInferenceTransformer.StreamLineDecryptor}.
   */
  private static ResponseBody transformSse(
      ResponseBody upstream,
      byte[] sessionKey,
      CmaasProtocolProxy.ParsedRequest openAi,
      AnthropicMessages.Parsed anthropic,
      int httpStatusCode,
      Headers responseHeaders,
      SessionManager.RequestReport report) {
    if (upstream == null) {
      return null;
    }
    EncryptedInferenceTransformer.StreamLineDecryptor decryptor =
        new EncryptedInferenceTransformer.StreamLineDecryptor(
            sessionKey, openAi, anthropic, responseHeaders, report, false, httpStatusCode);
    Source transforming = new SseDecryptingSource(upstream.source(), decryptor);
    BufferedSource buffered = Okio.buffer(transforming);
    return ResponseBody.create(upstream.contentType(), -1L, buffered);
  }

  /**
   * OkHttp-side line pump for the shared stream decryptor: reads upstream lines, feeds them to
   * {@link EncryptedInferenceTransformer.StreamLineDecryptor} and drains whatever transformed
   * output is ready.
   */
  private static final class SseDecryptingSource extends ForwardingSource {
    private final BufferedSource upstream;
    private final EncryptedInferenceTransformer.StreamLineDecryptor decryptor;

    SseDecryptingSource(
        Source upstream, EncryptedInferenceTransformer.StreamLineDecryptor decryptor) {
      super(upstream);
      this.upstream = Okio.buffer(upstream);
      this.decryptor = decryptor;
    }

    @Override
    public long read(Buffer sink, long byteCount) throws IOException {
      if (byteCount == 0) {
        return 0;
      }
      // Drain transformed bytes already buffered first; then consume upstream lines until one
      // produces output (the decryptor may suppress a line, e.g. native id:/event: markers).
      while (decryptor.outputSize() == 0) {
        if (decryptor.isTerminated()) {
          Throwable error = decryptor.terminalError();
          if (error != null) {
            throw new IOException("CMaaS stream failed: " + CmaasErrors.message(error), error);
          }
          return -1;
        }
        String line = upstream.readUtf8Line();
        if (line == null) {
          decryptor.onEof();
          continue;
        }
        decryptor.onLine(line);
      }
      return decryptor.drain(sink, byteCount);
    }
  }

  // ------------------------------------------------------------------
  // Helpers
  // ------------------------------------------------------------------

  private static byte[] readRequestBody(RequestBody body) throws IOException {
    Buffer sink = new Buffer();
    body.writeTo(sink);
    return sink.readByteArray();
  }

  private static <T> List<T> parseList(JsonElement el, Class<T> type) {
    if (el == null || el.isJsonNull()) {
      return null;
    }
    java.lang.reflect.Type listType =
        com.google.gson.reflect.TypeToken.getParameterized(java.util.List.class, type).getType();
    return Json.gson().fromJson(el, listType);
  }
}
