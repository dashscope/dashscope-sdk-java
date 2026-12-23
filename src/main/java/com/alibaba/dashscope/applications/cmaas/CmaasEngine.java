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

import com.alibaba.dashscope.applications.cmaas.model.TransparencyLogConfig;
import com.alibaba.dashscope.applications.cmaas.transparency.RekorV1ServiceConfig;
import com.alibaba.dashscope.applications.cmaas.utils.HeaderUtils;
import com.alibaba.dashscope.applications.cmaas.utils.Json;
import com.alibaba.dashscope.errors.ApiStatusException;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import okhttp3.Headers;

/**
 * The confidential-inference engine as a standalone component: session pooling, TDX attestation and
 * key negotiation, envelope sealing, response/SSE decryption and recovery — without owning the HTTP
 * stack.
 *
 * <p>The host drives the exchange and the engine only moves plaintext across the boundary:
 *
 * <ol>
 *   <li>{@link #encrypt} takes an explicit {@link Protocol} and a plaintext DashScope, OpenAI Chat
 *       or Anthropic request, negotiates or reuses a session and returns a {@link SealedRequest}
 *       whose {@link HttpRequest} is the request to send. The request carries the session id that
 *       holds cache affinity.
 *   <li>{@link #decrypt} turns the gateway response to a sealed request back into plaintext in the
 *       same protocol; {@link #decryptStream} does so line by line for SSE bodies.
 *   <li>On a recoverable session failure (HTTP 422, or an SSE stream ending on that error), pass
 *       the failed {@link SealedRequest} to {@link #recover} to re-seal its original request for a
 *       resend. Always use the returned {@link SealedRequest} for that attempt.
 * </ol>
 *
 * <p>{@link SealedRequest#originalRequest()} retains the plaintext request string for recovery;
 * session handles and decryptors keep no copy of it, although the transparency report may hold
 * request messages until the request completes. Response conversion keeps the settings selected by
 * the initial encryption.
 *
 * <p>The host owns inference I/O, but {@code encrypt} and {@code recover} may synchronously perform
 * session negotiation and block the calling thread. In push-based stacks (Zuul 2, Reactor Netty,
 * servlet async), invoke them on a worker executor, not an event-loop thread. Dispatch completion
 * back to the host's I/O executor before accessing connections confined to that executor.
 *
 * <p>Decide recovery before committing a failed attempt's HTTP status/body or SSE terminal output
 * downstream. Successful recovery discards that attempt's error output; rejected or exhausted
 * recovery sends only the final error. Normal successful SSE output can be forwarded incrementally;
 * the engine prohibits replay once it has returned a business frame.
 *
 * <p>On downstream disconnect, the host cancels inference I/O, closes its decryptor and request
 * handle, and stops scheduling resends. Closing them does not cancel negotiation already in
 * progress; the host must also discard any result that arrives after disconnect. Once {@link
 * #close()} starts, calls from other threads fail fast (or return, for close-style calls) instead
 * of queueing behind it.
 *
 * <p>What never crosses the boundary: session keys. {@link SessionHandle} exposes identifiers and
 * attestation only; sealing stays inside the engine.
 */
public final class CmaasEngine implements AutoCloseable {

  /** Fresh negotiations one request may take after its rekey budget is spent. */
  public static final int MAX_RENEGOTIATIONS = 2;

  private final SessionManager manager;
  // Handles are used from arbitrary host threads, so the SessionManager read lock (thread-owned)
  // cannot outlive acquire(); the engine guards key material with its own lock instead. Operations
  // are never held across host I/O, so a host may call close() from any thread without deadlock.
  // Entry uses tryLock behind the closing flag: a pending close() must not park host threads
  // behind an in-flight negotiation.
  private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
  private final Set<HandleReference> handles = ConcurrentHashMap.newKeySet();
  private final ReferenceQueue<SessionHandle> collectedHandles = new ReferenceQueue<>();
  private final Set<WeakReference<SseDecryptor>> decryptors = ConcurrentHashMap.newKeySet();
  private volatile boolean closing;
  private volatile boolean closed;

  private CmaasEngine(Options options) {
    if (options == null) {
      throw new ValidationException("options are required");
    }
    Options engineOptions =
        new Options()
            .setEndpoint(options.getEndpoint())
            .setBaseUrl(options.getBaseUrl())
            .setWorkspace(options.getWorkspace())
            .setRegion(options.getRegion())
            .setApiKey(options.getApiKey())
            .setModel(options.getModel())
            .setReuseSession(options.isReuseSession())
            .setPubKeyCacheTtl(options.getPubKeyCacheTtl())
            .setGatewayExtraHeaders(options.getGatewayExtraHeaders())
            .setTransparencyLogs(copyTransparencyLogs(options.getTransparencyLogs()))
            .setTransparencyReportDir(options.getTransparencyReportDir())
            .setNoPromptInTransparencyReport(options.isNoPromptInTransparencyReport())
            .setDisableTransparencyReport(options.isDisableTransparencyReport())
            .setPccsUrl(options.getPccsUrl())
            .setHttpClient(options.getHttpClient())
            .setAllowAttestationFallback(options.isAllowAttestationFallback())
            .setSessionsPerModel(options.getSessionsPerModel())
            .setSessionTtl(options.getSessionTtl())
            .setShortSessionShards(options.getShortSessionShards())
            .setAffinityLongRequestTokens(options.getAffinityLongRequestTokens())
            .setAffinityHashWindowTokens(options.getAffinityHashWindowTokens());
    manager = SessionManager.create(engineOptions);
  }

  // Copy caller-owned transparency log configs so later mutation stays local to the engine.
  private static List<TransparencyLogConfig> copyTransparencyLogs(
      List<TransparencyLogConfig> configs) {
    if (configs == null) {
      return null;
    }
    List<TransparencyLogConfig> copies = new ArrayList<>(configs.size());
    for (TransparencyLogConfig config : configs) {
      if (config == null) {
        copies.add(null);
        continue;
      }
      Object value = config.getConfig();
      if (value instanceof RekorV1ServiceConfig) {
        RekorV1ServiceConfig source = (RekorV1ServiceConfig) value;
        RekorV1ServiceConfig copy = new RekorV1ServiceConfig();
        copy.setLogUrl(source.getLogUrl());
        copy.setRekorV1PubKeyPem(source.getRekorV1PubKeyPem());
        copy.setLogEntryPubKeyPem(source.getLogEntryPubKeyPem());
        value = copy;
      }
      copies.add(new TransparencyLogConfig(config.getType(), value));
    }
    return copies;
  }

  /** Creates an engine from the same options a {@link Client} takes. */
  public static CmaasEngine create(Options options) {
    return new CmaasEngine(options);
  }

  // ------------------------------------------------------------------
  // Interface 1: encrypt (session negotiation + sealing)
  // ------------------------------------------------------------------

  /**
   * Seals a plaintext DashScope, OpenAI Chat or Anthropic request in the explicitly selected {@code
   * protocol}; a missing protocol fails closed before the body is parsed. Affinity headers
   * (case-insensitive names, may be null) select the pooled session and are not forwarded on the
   * wire. The returned request retains {@code originalRequest}. May block on negotiation; invoke on
   * a worker executor.
   */
  public SealedRequest encrypt(
      Protocol protocol, String originalRequest, Map<String, String> affinityHeaders) {
    if (!enter()) {
      throw engineClosed();
    }
    try {
      EngineProtocol.Parsed parsed;
      Headers affinity;
      ensureOpen();
      parsed = EngineProtocol.parse(originalRequest, protocol);
      affinity = HeaderUtils.fromMap(affinityHeaders);
      return encryptFresh(
          parsed.envelope,
          affinity,
          null,
          0,
          openRequest(parsed.envelope),
          parsed.protocol,
          originalRequest);
    } finally {
      exit();
    }
  }

  private SealedRequest encryptFresh(
      CmaasJsonClient.Envelope env,
      Headers affinity,
      SessionState state,
      int renegotiations,
      SessionManager.RequestReport report,
      EngineProtocol protocol,
      String originalRequest) {
    SessionManager.SessionHolder holder = null;
    try {
      holder = manager.acquire(env.model, affinity, env.messages, env.tools);
      return sealNew(
          holder, env.envelope, affinity, state, renegotiations, report, protocol, originalRequest);
    } catch (RuntimeException e) {
      finishRequest(report, e);
      throw e;
    } finally {
      manager.release(holder);
    }
  }

  /**
   * Seals another request under the session of {@code sealed}, in the explicitly selected {@code
   * protocol}. Returns an independent request, retaining its own {@code originalRequest}, with the
   * same cache affinity. The session must remain valid; otherwise call {@link #encrypt(Protocol,
   * String, Map)} to negotiate a new one.
   */
  public SealedRequest encrypt(SealedRequest sealed, Protocol protocol, String originalRequest) {
    if (!enter()) {
      throw engineClosed();
    }
    try {
      SessionHandle session;
      CmaasJsonClient.Envelope env;
      EngineProtocol parsedProtocol;
      ensureOpen();
      session = sessionOf(sealed);
      EngineProtocol.Parsed parsed = EngineProtocol.parse(originalRequest, protocol);
      env = parsed.envelope;
      parsedProtocol = parsed.protocol;
      synchronized (session) {
        session.ensureUsable();
        if (!session.model().equals(env.model)) {
          throw new ValidationException("request model does not match session model");
        }
        return sealNew(
            session.state.snapshot(),
            env.envelope,
            session.affinity,
            session.state,
            0,
            openRequest(env),
            parsedProtocol,
            originalRequest);
      }
    } finally {
      exit();
    }
  }

  // ------------------------------------------------------------------
  // Interface 2: decrypt
  // ------------------------------------------------------------------

  /**
   * Turns the gateway response to {@code sealed} into plaintext in the protocol selected by {@link
   * #encrypt}. {@code status} separates success from errors, {@code responseHeaders} may be {@code
   * null} and only supply header-only request ids, and {@code body} is the raw upstream body. A
   * non-2xx body is decrypted and thrown as an {@link ApiStatusException}. Before committing an
   * error status/body downstream, decide whether to {@link #recover(SealedRequest, Protocol, int,
   * Map, byte[])} with the same status, headers and body. Successful recovery discards the failed
   * attempt's response and resends the returned request; rejected or exhausted recovery sends only
   * the final error.
   */
  public String decrypt(
      SealedRequest sealed, int status, Map<String, List<String>> responseHeaders, byte[] body) {
    if (!enter()) {
      throw engineClosed();
    }
    try {
      ensureOpen();
      SessionHandle session = sessionOf(sealed);
      synchronized (session) {
        byte[] key = session.usableKey();
        if (status < 200 || status >= 300) {
          ApiStatusException error =
              toApiStatusException(gatewayFailure(key, status, responseHeaders, body));
          if (status == 422 && CmaasErrors.isRecoverableSessionError(error)) {
            session.pendingError = error;
          } else {
            session.complete(error);
          }
          throw error;
        }
        try {
          String plaintext = unseal(session, key, responseHeaders, body);
          session.complete();
          return plaintext;
        } catch (RuntimeException e) {
          session.complete(e);
          throw e;
        }
      }
    } finally {
      exit();
    }
  }

  /**
   * Creates a stateful decryptor for one 2xx SSE response to {@code sealed}. Feed every upstream
   * line in order and call {@link SseDecryptor#finish()} at EOF, or {@link SseDecryptor#close()} on
   * abandonment. A non-2xx JSON body goes to {@link #decrypt}; a non-2xx SSE body goes to {@link
   * #decryptStream(SealedRequest, int, Map)} with the actual upstream status. Supply upstream
   * headers to retain header-only request ids.
   *
   * <p>After each {@link SseDecryptor#onLine(String)} or {@code finish()}, check {@link
   * SseDecryptor#terminalError()} before forwarding the returned text. Hold pending error-event
   * framing across calls, including native event/comment lines preceding its data. On successful
   * {@link #recover(SealedRequest, Protocol, SseDecryptor)}, discard the failed attempt's pending
   * output (including any {@code [DONE]}), close its decryptor, and resend using the returned
   * request. If recovery is rejected or exhausted, forward only the final error. Do not commit a
   * downstream HTTP error status before that decision. Normal successful output can be forwarded
   * incrementally; replay is prohibited once the engine has returned a business frame.
   */
  public SseDecryptor decryptStream(SealedRequest sealed) {
    return decryptStream(sealed, null);
  }

  /**
   * Creates a decryptor with upstream headers supplying request ids for audit and stream errors.
   */
  public SseDecryptor decryptStream(
      SealedRequest sealed, Map<String, List<String>> responseHeaders) {
    return decryptStream(sealed, 0, responseHeaders);
  }

  /**
   * Creates a decryptor for an SSE body answered with HTTP {@code status}. A status of 400 or above
   * classifies every native frame as an error and never treats {@code [DONE]} as success; pass 0
   * when the status is unknown.
   */
  public SseDecryptor decryptStream(
      SealedRequest sealed, int status, Map<String, List<String>> responseHeaders) {
    if (!enter()) {
      throw engineClosed();
    }
    try {
      ensureOpen();
      SessionHandle session = sessionOf(sealed);
      Headers headers = HttpGateway.headersOf(responseHeaders);
      synchronized (session) {
        SseDecryptor decryptor =
            new SseDecryptor(
                this,
                session,
                new EncryptedInferenceTransformer.StreamLineDecryptor(
                    session.usableKey(), null, null, headers, null, true, status));
        if (session.report != null) {
          session.report.requestId(HttpGateway.gatewayRequestId("", headers));
        }
        decryptor.reference = new WeakReference<>(decryptor);
        decryptors.add(decryptor.reference);
        return decryptor;
      }
    } finally {
      exit();
    }
  }

  // ------------------------------------------------------------------
  // Interface 3: 422 recovery
  // ------------------------------------------------------------------

  /**
   * Handles a failed attempt of {@code sealed} and returns a request to resend. The engine re-seals
   * {@link SealedRequest#originalRequest()}; {@code protocol} must match the one used to encrypt
   * it. {@code status}, {@code responseHeaders} (may be {@code null}) and {@code body} are the raw
   * upstream response: status gates recovery, headers supply header-only request ids, and the body
   * is decrypted with the failed session's current managed key before any refresh. If it is a
   * recoverable session error ({@code SessionKeyUnavailable} / HTTP 422), the engine rekeys the
   * session — the first recovery keeps the session id, later ones switch to a fresh one — and
   * re-seals the original request; once the retry budget is spent it drops the session and
   * negotiates a new one. Any other failure is thrown as an {@link ApiStatusException}.
   *
   * <p>A missing or mismatched protocol throws {@link ValidationException} before negotiation,
   * without consuming a retry or completing the request. The initial response conversion settings
   * remain unchanged.
   *
   * <p>Use the returned request for the resend: recovery may have replaced the session. When the
   * retry budget is exhausted the passed request's session is closed (it was invalidated); every
   * other outcome keeps it usable. A request renegotiates at most {@value #MAX_RENEGOTIATIONS}
   * times after its budget is spent; the next recoverable failure is thrown as the gateway's {@link
   * ApiStatusException} so a host loop on 422 always terminates. Failed rekey negotiation preserves
   * the request for another recovery without consuming its rekey budget. A stream that has already
   * returned a business frame cannot be replayed.
   *
   * <p>This call may block on key negotiation; invoke on a worker executor, not an event loop.
   * Decide recovery before committing the failed attempt's response downstream. A successful return
   * means discard that response and resend; a terminal failure means send only the final error. If
   * downstream disconnected during negotiation, close the returned request's session without
   * sending its request.
   */
  public SealedRequest recover(
      SealedRequest sealed,
      Protocol protocol,
      int status,
      Map<String, List<String>> responseHeaders,
      byte[] body) {
    if (!enter()) {
      throw engineClosed();
    }
    try {
      ensureOpen();
      SessionHandle session = sessionOf(sealed);
      synchronized (session) {
        CmaasJsonClient.Envelope env = recoveryRequest(session, protocol, sealed.originalRequest);
        ApiStatusException failure =
            toApiStatusException(
                gatewayFailure(session.usableKey(), status, responseHeaders, body));
        return recoverFrom(session, env, status, failure, sealed.originalRequest);
      }
    } finally {
      exit();
    }
  }

  /**
   * Same as {@link #recover(SealedRequest, Protocol, int, Map, byte[])} for a stream of {@code
   * sealed} that ended on an error frame (for example a 200 SSE whose first frame is a marked 422):
   * the failure is the decryptor's already-decrypted {@link SseDecryptor#terminalError()}, so no
   * response is passed. The decryptor must come from {@link #decryptStream} on the same request.
   * May block on negotiation; invoke on a worker executor. Hold terminal output until this call
   * returns or fails: discard it on success, otherwise send only the final error. Close the old
   * decryptor after the decision and resend the returned request.
   */
  public SealedRequest recover(SealedRequest sealed, Protocol protocol, SseDecryptor decryptor) {
    if (!enter()) {
      throw engineClosed();
    }
    try {
      ensureOpen();
      SessionHandle session = sessionOf(sealed);
      if (decryptor == null) {
        throw new ValidationException("decryptor is required");
      }
      if (decryptor.engine != this) {
        throw new ValidationException("decryptor belongs to a different engine");
      }
      if (decryptor.session != session) {
        throw new ValidationException("decryptor does not belong to sealed request");
      }
      // Read under the decryptor monitor before taking the session monitor (stream lock order).
      Throwable error = decryptor.terminalError();
      if (error == null) {
        throw new ValidationException("stream has not failed");
      }
      ApiStatusException failure = toApiStatusException(error);
      int status = failure.getStatusCode() == null ? 0 : failure.getStatusCode();
      synchronized (session) {
        session.ensureUsable();
        CmaasJsonClient.Envelope env = recoveryRequest(session, protocol, sealed.originalRequest);
        return recoverFrom(session, env, status, failure, sealed.originalRequest);
      }
    } finally {
      exit();
    }
  }

  private CmaasJsonClient.Envelope recoveryRequest(
      SessionHandle session, Protocol protocol, String originalRequest) {
    if (protocol == null) {
      throw new ValidationException("protocol is required");
    }
    if (!session.protocol.is(protocol)) {
      throw new ValidationException("request protocol does not match original request protocol");
    }
    try {
      EngineProtocol.Parsed parsed = EngineProtocol.parse(originalRequest, protocol);
      CmaasJsonClient.Envelope env = parsed.envelope;
      if (!session.model().equals(env.model)) {
        throw new ValidationException("request model does not match session model");
      }
      if (session.stream != isStream(env.envelope)) {
        throw new ValidationException(
            "request stream mode does not match original request stream mode");
      }
      // Reuse sealing validation before negotiation can consume recovery budget.
      EncryptedInferenceTransformer.encryptEnvelope(
          env.envelope, session.usableKey(), session.keyId());
      return env;
    } catch (ValidationException e) {
      throw e;
    } catch (RuntimeException e) {
      throw new ValidationException("invalid original request: " + CmaasErrors.message(e), e);
    }
  }

  private SealedRequest recoverFrom(
      SessionHandle session,
      CmaasJsonClient.Envelope env,
      int status,
      ApiStatusException failure,
      String originalRequest) {
    session.pendingError = failure;
    if (status != 422
        || !CmaasErrors.isRecoverableSessionError(failure)
        || session.streamDelivered) {
      session.complete(failure);
      throw failure;
    }
    if (session.requestCompleted) {
      throw new ValidationException("request has already completed");
    }
    // A recovery must publish its key before another recovery can consume and replace it.
    synchronized (session.state) {
      SessionManager.Session failedSession = session.holder.session();
      if (session.recovery < manager.maxRetries()) {
        try {
          manager.refresh(session.holder, failedSession, session.recovery);
        } catch (RuntimeException e) {
          session.pendingError = e;
          throw e;
        }
        try {
          session.recovery++;
          SealedRequest resealed =
              new SealedRequest(session, sealSpec(session, env.envelope), originalRequest);
          session.state.update(session.holder);
          session.pendingError = null;
          return resealed;
        } catch (RuntimeException e) {
          session.complete(e);
          throw e;
        }
      }
      try {
        manager.invalidate(session.holder, failedSession);
        try {
          if (session.renegotiations >= MAX_RENEGOTIATIONS) {
            throw failure;
          }
          SealedRequest renegotiated =
              encryptFresh(
                  env,
                  session.affinity,
                  session.state,
                  session.renegotiations + 1,
                  session.report,
                  session.protocol,
                  originalRequest);
          session.takeReport();
          session.state.update(renegotiated.session().holder);
          return renegotiated;
        } finally {
          session.close();
        }
      } catch (RuntimeException e) {
        session.complete(e);
        throw e;
      }
    }
  }

  /** Number of cached sessions across all models; 0 once {@link #close()} has started. */
  public int sessionCount() {
    if (!enter()) {
      return 0;
    }
    try {
      return manager.totalSessions();
    } finally {
      exit();
    }
  }

  /**
   * Number of models that have served at least one request; 0 once {@link #close()} has started.
   */
  public int modelCount() {
    if (!enter()) {
      return 0;
    }
    try {
      return manager.modelCount();
    } finally {
      exit();
    }
  }

  /** Test hook mirroring {@link Client#addPubKeyCacheForTest}. */
  void addPubKeyCacheForTest(String pubKeyPem, Instant verifiedAt) {
    manager.addPubKeyCacheForTest(pubKeyPem, verifiedAt);
  }

  /**
   * Drops cached sessions and zeroes all managed session keys; outstanding handles stop working.
   * Waits for engine calls already in progress (which may include a negotiation); from the moment
   * it starts, calls on other threads fail with "engine is closed" instead of waiting, and handle
   * or decryptor {@code close()} calls return at once because this method closes them.
   */
  @Override
  public void close() {
    closing = true;
    lock.writeLock().lock();
    try {
      if (closed) {
        return;
      }
      closed = true;
      for (WeakReference<SseDecryptor> reference : decryptors) {
        SseDecryptor decryptor = reference.get();
        if (decryptor != null) {
          decryptor.close();
        }
      }
      decryptors.clear();
      for (HandleReference reference : handles) {
        SessionHandle handle = reference.get();
        if (handle != null) {
          handle.close();
        } else {
          reference.collect(this);
        }
      }
      handles.clear();
      drainCollectedHandles();
      manager.close();
    } finally {
      lock.writeLock().unlock();
    }
  }

  // ------------------------------------------------------------------
  // Public value types
  // ------------------------------------------------------------------

  /** Wire protocol of the plaintext request passed to {@link #encrypt}. */
  public enum Protocol {
    /** DashScope native generation request. */
    DASHSCOPE,
    /** OpenAI Chat Completions request. */
    OPENAI_CHAT_COMPLETION,
    /** Anthropic Messages request. */
    ANTHROPIC_MESSAGES
  }

  /**
   * The result of {@link #encrypt}: the session it was sealed under, the sealed request to send,
   * and the original plaintext request it was sealed from.
   */
  public static final class SealedRequest {

    private final SessionHandle session;
    private final HttpRequest request;
    private final String originalRequest;

    private SealedRequest(SessionHandle session, HttpRequest request, String originalRequest) {
      this.session = session;
      this.request = request;
      this.originalRequest = originalRequest;
    }

    /** The session this request was sealed under; close it when the request is finished. */
    public SessionHandle session() {
      return session;
    }

    /** The plaintext request string exactly as passed to {@link #encrypt}. */
    public String originalRequest() {
      return originalRequest;
    }

    /**
     * The exact HTTP request to send: URL, headers (authorization, {@code X-DashScope-SessionId},
     * SSE negotiation) and encrypted body bytes, with the gateway timeouts applied.
     */
    public HttpRequest request() {
      return request;
    }
  }

  /**
   * A request-local view of a negotiated session, exposed as identifiers plus attestation. Its key
   * remains in the engine's session manager; the handle keeps no copy of the original request.
   */
  public static final class SessionHandle implements AutoCloseable {

    private final CmaasEngine engine;
    private final SessionManager.SessionHolder holder;
    private final Headers affinity;
    private final SessionState state;
    private final EngineProtocol protocol;
    private final int renegotiations;
    private final boolean stream;
    private HandleReference reference;
    private SessionManager.RequestReport report;
    private Throwable pendingError;
    private int recovery;
    private boolean closed;
    private boolean requestCompleted;
    private boolean streamDelivered;

    private SessionHandle(
        CmaasEngine engine,
        SessionManager.SessionHolder holder,
        boolean stream,
        Headers affinity,
        SessionState state,
        int renegotiations,
        int recovery,
        SessionManager.RequestReport report,
        EngineProtocol protocol) {
      this.engine = engine;
      this.holder = holder;
      this.stream = stream;
      this.report = report;
      this.protocol = protocol;
      this.affinity = affinity;
      this.state = state == null ? new SessionState(holder) : state;
      this.renegotiations = renegotiations;
      this.recovery = recovery;
    }

    /** The session id sent on the wire ({@code X-DashScope-SessionId}). */
    public synchronized String sessionId() {
      return holder.session().getId();
    }

    /** The key id the gateway assigned to this session's key. */
    public synchronized String keyId() {
      return holder.session().getKeyId();
    }

    /** The attested gateway measurement this session was negotiated with. */
    public synchronized AttestationResult attestation() {
      return holder.session().getAttestation();
    }

    /** The model this session was negotiated for. */
    public synchronized String model() {
      return holder.session().getModel();
    }

    /** When this session was negotiated. */
    public synchronized Instant createdAt() {
      return holder.session().getCreatedAt();
    }

    /** Releases the local view and retained pool reference without altering the managed key. */
    @Override
    public void close() {
      if (!engine.enter()) {
        return; // The closing engine closes every handle it tracks.
      }
      try {
        synchronized (this) {
          if (closed) {
            return;
          }
          closed = true;
          if (pendingError != null) {
            complete(pendingError);
          } else {
            finish(CmaasErrors.of("request closed before completion"));
          }
        }
        engine.handles.remove(reference);
        reference.release(engine);
      } finally {
        engine.exit();
      }
    }

    private synchronized String endpoint() {
      return holder.endpoint();
    }

    /** Returns the managed session key while the engine lifecycle lock protects it. */
    private synchronized byte[] usableKey() {
      ensureUsableLocked();
      byte[] key = holder.session().key;
      if (key == null) {
        throw CmaasErrors.of("session key is unavailable");
      }
      return key;
    }

    private synchronized void complete() {
      finish(null);
    }

    private synchronized void complete(Throwable error) {
      finish(error);
    }

    /** Ends the request; host abandonment carries a null error and is not a failure. */
    private synchronized void finish(Throwable error) {
      requestCompleted = true;
      pendingError = null;
      engine.finishRequest(takeReport(), error);
    }

    private synchronized SessionManager.RequestReport takeReport() {
      SessionManager.RequestReport taken = report;
      report = null;
      if (reference != null) {
        reference.reportDone();
      }
      return taken;
    }

    private synchronized void reportLine(String line) {
      if (report == null) {
        return;
      }
      String trimmed = line.trim();
      if (trimmed.startsWith("data:")) {
        String data = trimmed.substring("data:".length()).trim();
        if (!"[DONE]".equals(data)) {
          try {
            JsonElement frame = JsonParser.parseString(data);
            if (frame != null && frame.isJsonObject()) {
              report.frame(frame.getAsJsonObject());
            }
          } catch (RuntimeException ignored) {
            // Malformed payloads are classified by the decryptor, not audit metadata parsing.
          }
        }
      }
    }

    private synchronized void ensureUsable() {
      ensureUsableLocked();
    }

    private void ensureUsableLocked() {
      if (closed) {
        throw CmaasErrors.of("session handle is closed");
      }
      if (engine.closed) {
        throw CmaasErrors.of("engine is closed");
      }
    }
  }

  /**
   * The line-driven SSE decryptor: one upstream line in, zero or more downstream characters out.
   * Frames are decrypted and converted to the request's protocol. Native DashScope frames preserve
   * gateway framing; Chat and Anthropic frames use their respective SSE formats.
   */
  public static final class SseDecryptor implements AutoCloseable {

    private final CmaasEngine engine;
    private final SessionHandle session;
    private final EncryptedInferenceTransformer.StreamLineDecryptor delegate;
    private final EngineProtocol.Stream view;
    private WeakReference<SseDecryptor> reference;
    private ApiStatusException failure;
    private boolean finished;
    private boolean destroyed;

    private SseDecryptor(
        CmaasEngine engine,
        SessionHandle session,
        EncryptedInferenceTransformer.StreamLineDecryptor delegate) {
      this.engine = engine;
      this.session = session;
      this.delegate = delegate;
      this.view = session.protocol.newStream();
    }

    /**
     * Feeds one upstream line (without its terminator) and returns protocol-formatted text,
     * possibly empty or spanning several lines. Check {@link #terminalError()} before forwarding
     * it: error output, including {@code [DONE]}, must wait for the recovery decision. Preserve
     * pending error-event framing across calls.
     */
    public String onLine(String line) {
      if (!engine.enter()) {
        synchronized (this) {
          if (destroyed) {
            throw CmaasErrors.of("decryptor is closed");
          }
          if (finished) {
            return "";
          }
        }
        throw engineClosed();
      }
      try {
        synchronized (this) {
          if (destroyed) {
            throw CmaasErrors.of("decryptor is closed");
          }
          if (finished) {
            return "";
          }
          engine.ensureOpen();
          try {
            session.reportLine(line);
            delegate.onLine(line);
            String output =
                view.translate(
                    delegate.drainText(), delegate.isTerminated(), delegate.terminalError());
            String trimmed = line.trim();
            if (!output.isEmpty()
                && trimmed.startsWith("data:")
                && !"[DONE]".equals(trimmed.substring("data:".length()).trim())
                && terminalError() == null) {
              synchronized (session) {
                session.streamDelivered = true;
              }
            }
            if (delegate.isTerminated() || view.translationError() != null) {
              finished = true;
              finishView();
            }
            return output;
          } catch (java.io.IOException | RuntimeException e) {
            failure = CmaasErrors.of("failed to decrypt stream line: " + CmaasErrors.message(e), e);
            finished = true;
            finishView();
            throw failure;
          }
        }
      } finally {
        engine.exit();
      }
    }

    /**
     * Signals upstream EOF and returns protocol-formatted tail text (empty for a clean native
     * stream). Idempotent. Check {@link #terminalError()} before forwarding the tail.
     */
    public String finish() {
      if (!engine.enter()) {
        return ""; // The closing engine closes every decryptor it tracks.
      }
      try {
        synchronized (this) {
          if (finished) {
            return "";
          }
          finished = true;
          try {
            delegate.onEof();
            return view.translate(
                delegate.drainText(), delegate.isTerminated(), delegate.terminalError());
          } catch (RuntimeException e) {
            failure = CmaasErrors.of("failed to convert stream: " + CmaasErrors.message(e), e);
            throw failure;
          } finally {
            finishView();
          }
        }
      } finally {
        engine.exit();
      }
    }

    /** True once the stream reached a terminal frame, {@code [DONE]}, error or EOF. */
    public synchronized boolean isTerminated() {
      return finished || delegate.isTerminated();
    }

    /**
     * True when the stream ended on a terminal frame or {@code [DONE]} rather than a truncation.
     */
    public synchronized boolean isBusinessComplete() {
      return terminalError() == null && delegate.isBusinessComplete();
    }

    /** The failure that ended the stream, or {@code null}. */
    public synchronized Throwable terminalError() {
      if (failure != null) {
        return failure;
      }
      Throwable upstream = delegate.terminalError();
      return upstream != null ? upstream : view.translationError();
    }

    /**
     * Closes the response conversion view without altering the managed session key. Idempotent;
     * later calls to {@link #onLine} fail because the decryptor is closed.
     */
    @Override
    public void close() {
      if (!engine.enter()) {
        synchronized (this) {
          if (finished) {
            destroyed = true; // Already released; an unfinished one is closed by the engine.
          }
        }
        return;
      }
      try {
        synchronized (this) {
          if (destroyed) {
            return;
          }
          destroyed = true;
          if (!finished) {
            failure = CmaasErrors.of("stream closed before completion");
          }
          finished = true;
          finishView();
        }
      } finally {
        engine.exit();
      }
    }

    private void finishView() {
      view.close();
      if (!engine.decryptors.remove(reference)) {
        return;
      }
      Throwable error = terminalError();
      synchronized (session) {
        if (!session.streamDelivered
            && error instanceof ApiStatusException
            && Integer.valueOf(422).equals(((ApiStatusException) error).getStatusCode())
            && CmaasErrors.isRecoverableSessionError(error)) {
          if (!session.requestCompleted) {
            session.pendingError = error;
          }
        } else {
          session.finish(error);
        }
      }
    }
  }

  // ------------------------------------------------------------------
  // Helpers
  // ------------------------------------------------------------------

  private static final class SessionState {
    private SessionManager.SessionHolder current;

    private SessionState(SessionManager.SessionHolder holder) {
      current = holder.copy();
    }

    private synchronized SessionManager.SessionHolder snapshot() {
      return current.copy();
    }

    private synchronized void update(SessionManager.SessionHolder fresh) {
      current = fresh.copy();
    }
  }

  private static final class HandleReference extends WeakReference<SessionHandle> {
    private SessionManager.SessionHolder holder;
    private SessionManager.RequestReport report;
    private boolean released;

    private HandleReference(SessionHandle handle, ReferenceQueue<SessionHandle> queue) {
      super(handle, queue);
      this.holder = handle.holder;
      this.report = handle.report;
    }

    private synchronized void reportDone() {
      report = null;
    }

    /** Settles a handle the host dropped without closing and releases its pool reference. */
    private void collect(CmaasEngine engine) {
      SessionManager.RequestReport collectedReport;
      synchronized (this) {
        if (released) {
          return;
        }
        collectedReport = report;
      }
      engine.finishRequest(
          collectedReport, CmaasErrors.of("request handle was collected before completion"));
      release(engine);
    }

    private synchronized void release(CmaasEngine engine) {
      if (!released) {
        released = true;
        engine.manager.releaseRetained(holder);
        holder = null;
        report = null;
        clear();
      }
    }
  }

  private SealedRequest sealNew(
      SessionManager.SessionHolder holder,
      JsonObject envelope,
      Headers affinity,
      SessionState state,
      int renegotiations,
      SessionManager.RequestReport report,
      EngineProtocol protocol,
      String originalRequest) {
    // A renegotiated request starts with its rekey budget already spent.
    int recovery = renegotiations > 0 ? manager.maxRetries() : 0;
    SessionHandle handle =
        new SessionHandle(
            this,
            holder,
            isStream(envelope),
            affinity,
            state,
            renegotiations,
            recovery,
            report,
            protocol);
    HttpRequest spec;
    try {
      spec = sealSpec(handle, envelope);
    } catch (RuntimeException e) {
      handle.complete(e);
      throw e;
    }
    manager.retain(holder);
    handle.reference = new HandleReference(handle, collectedHandles);
    handles.add(handle.reference);
    return new SealedRequest(handle, spec, originalRequest);
  }

  /** Seals the supplied plaintext envelope with the managed session key. */
  private HttpRequest sealSpec(SessionHandle session, JsonObject plaintext) {
    synchronized (session) {
      byte[] key = session.usableKey();
      if (session.report != null) {
        session.report.session(session.holder.session());
      }
      JsonObject encrypted =
          EncryptedInferenceTransformer.encryptEnvelope(plaintext, key, session.keyId());
      return HttpGateway.buildSpec(
          session.endpoint(),
          manager.apiKey(),
          session.sessionId(),
          manager.gatewayExtraHeaders(),
          HttpGateway.encryptedRequest(encrypted),
          isStream(plaintext),
          HttpGateway.DEFAULT_CONNECT_TIMEOUT_MS,
          HttpGateway.DEFAULT_READ_TIMEOUT_MS);
    }
  }

  /** Decrypts a 2xx body into the plaintext gateway JSON. */
  private String unseal(
      SessionHandle session,
      byte[] sessionKey,
      Map<String, List<String>> responseHeaders,
      byte[] body) {
    Headers headers = HttpGateway.headersOf(responseHeaders);
    String headerRequestId = HttpGateway.gatewayRequestId("", headers);
    if (session.report != null) {
      session.report.requestId(headerRequestId);
    }
    HttpGateway.GatewayHttpResponse response;
    try {
      response =
          Json.gson()
              .fromJson(
                  new String(body, StandardCharsets.UTF_8), HttpGateway.GatewayHttpResponse.class);
    } catch (RuntimeException e) {
      throw CmaasErrors.withRequestId(
          CmaasErrors.of("failed to decode HTTP response: " + CmaasErrors.message(e), e),
          headerRequestId);
    }
    if (response == null) {
      throw CmaasErrors.withRequestId(
          CmaasErrors.of("failed to decode HTTP response: empty body"), headerRequestId);
    }
    response.requestId = HttpGateway.gatewayRequestId(response.requestId, headers);
    if (session.report != null) {
      session.report.requestId(response.requestId);
    }
    try {
      return session.protocol.toResponse(
          CmaasJsonClient.decryptedResponseJson(response, sessionKey));
    } catch (RuntimeException e) {
      if (response.requestId == null || response.requestId.isEmpty()) {
        throw e;
      }
      throw CmaasErrors.withRequestId(toApiStatusException(e), response.requestId);
    }
  }

  /** Classifies a failed response and decrypts an encrypted error message when present. */
  private Throwable gatewayFailure(
      byte[] sessionKey, int status, Map<String, List<String>> responseHeaders, byte[] body) {
    Throwable error =
        HttpGateway.gatewayError(status, body, HttpGateway.headersOf(responseHeaders));
    return HttpGateway.decryptGatewayError(error, sessionKey);
  }

  private static ApiStatusException toApiStatusException(Throwable error) {
    return error instanceof ApiStatusException
        ? (ApiStatusException) error
        : CmaasErrors.of(CmaasErrors.message(error), error);
  }

  private static void finishReport(SessionManager.RequestReport report, Throwable error) {
    try {
      report.finish(error);
    } catch (RuntimeException ignored) {
      // Best-effort audit callbacks must not interrupt completion or key cleanup.
    }
  }

  private SessionManager.RequestReport openRequest(CmaasJsonClient.Envelope env) {
    return manager.new RequestReport(env.model, env.messages);
  }

  /** Ends a request once; the report itself is idempotent. */
  private void finishRequest(SessionManager.RequestReport report, Throwable error) {
    if (report == null) {
      return;
    }
    finishReport(report, error);
  }

  private static ApiStatusException engineClosed() {
    return CmaasErrors.of("engine is closed");
  }

  /**
   * Enters an engine call. Fails once {@link #close()} has started so host threads never park
   * behind it; calls nested in one already holding the lifecycle lock always enter.
   */
  private boolean enter() {
    if (lock.getReadHoldCount() > 0 || lock.isWriteLockedByCurrentThread()) {
      lock.readLock().lock();
      return true;
    }
    // tryLock fails only while close() holds the write lock; the flag stops new calls barging
    // ahead of a close() still waiting for in-flight calls.
    return !closing && lock.readLock().tryLock();
  }

  private void exit() {
    lock.readLock().unlock();
  }

  private void ensureOpen() {
    if (closed) {
      throw engineClosed();
    }
    drainCollectedHandles();
    decryptors.removeIf(reference -> reference.get() == null);
  }

  private void drainCollectedHandles() {
    HandleReference reference;
    while ((reference = (HandleReference) collectedHandles.poll()) != null) {
      handles.remove(reference);
      reference.collect(this);
    }
  }

  private SessionHandle sessionOf(SealedRequest sealed) {
    if (sealed == null) {
      throw new ValidationException("sealed request is required");
    }
    requireOwned(sealed.session);
    return sealed.session;
  }

  private void requireOwned(SessionHandle session) {
    if (session == null) {
      throw new ValidationException("session handle is required");
    }
    if (session.engine != this) {
      throw new ValidationException("session handle belongs to a different engine");
    }
    session.ensureUsable();
  }

  static boolean isStream(JsonObject envelope) {
    JsonElement parameters = envelope.get("parameters");
    if (parameters == null || !parameters.isJsonObject()) {
      return false;
    }
    JsonElement stream = parameters.getAsJsonObject().get("stream");
    return stream != null
        && stream.isJsonPrimitive()
        && stream.getAsJsonPrimitive().isBoolean()
        && stream.getAsBoolean();
  }
}
