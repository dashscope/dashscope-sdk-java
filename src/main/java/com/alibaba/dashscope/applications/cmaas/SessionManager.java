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

import com.alibaba.dashscope.applications.cmaas.model.ChatCompletionRequest;
import com.alibaba.dashscope.applications.cmaas.model.ChatCompletionStreamOptions;
import com.alibaba.dashscope.applications.cmaas.model.Message;
import com.alibaba.dashscope.applications.cmaas.model.ToolFunction;
import com.alibaba.dashscope.applications.cmaas.tdx.QuoteVerifier;
import com.alibaba.dashscope.applications.cmaas.transparency.TranslogService;
import com.alibaba.dashscope.applications.cmaas.utils.CmaasHttpClientFactory;
import com.alibaba.dashscope.applications.cmaas.utils.CryptoUtils;
import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.SecureRandom;
import java.security.interfaces.ECPrivateKey;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.locks.ReentrantLock;
import okhttp3.Headers;
import okhttp3.OkHttpClient;

/**
 * Per-model session pools with LRU eviction and singleflight negotiation (port of {@code
 * sdk.SessionManager}). Use this for multi-model traffic or per-request affinity headers; for
 * single-model typed calls, {@link Client} is simpler.
 */
final class SessionManager implements AutoCloseable {

  static final int DEFAULT_SESSIONS_PER_MODEL = 8192;
  static final Duration DEFAULT_SESSION_TTL = Duration.ofSeconds(480);
  static final int DEFAULT_SHORT_SESSION_SHARDS = 64;
  static final int DEFAULT_MANAGER_RECOVERY_TRIES = 2;
  static final Duration DEFAULT_MANAGER_NEGOTIATION_TTL = Duration.ofSeconds(30);
  /** Max times a waiter retries after a transient negotiation-leader timeout. */
  private static final int MAX_LEADER_TIMEOUT_RETRIES = 3;

  private static boolean isTransientNegotiationTimeout(Throwable error) {
    Throwable c = error;
    while (c != null) {
      if (c instanceof NegotiationTimeoutException) {
        return true;
      }
      c = c.getCause();
    }
    return false;
  }

  private final OkHttpClient gatewayBase;
  private final String baseEndpoint;
  private final String apiKey;
  private final Headers gatewayExtraHeaders;

  private final Negotiation.KeyNegotiationVerifier verifier;
  private final Report.ReportWriter reportWriter;
  // Guarded by reportWriter: rejected calls after close must not reopen its output file.
  private boolean reportsClosed;
  private final boolean noPromptInTransparencyReport;

  private final int sessionsPerModel;
  private final Duration sessionTtl;
  private final int shortSessionShards;
  private final int affinityLongRequestTokens;
  private final int affinityHashWindowTokens;
  private final int maxRetries;

  /** Negotiation read timeout (ms); defaults to 30s, overridable for tests. */
  int negotiationTimeoutMs = HttpGateway.NEGOTIATION_TIMEOUT_MS;

  private final ReentrantLock mu = new ReentrantLock();
  private final Map<String, ModelState> models = new LinkedHashMap<>();
  // Retired keys must be zeroed at shutdown without keeping every negotiated key alive.
  private final java.util.Set<byte[]> sessionKeys =
      Collections.synchronizedSet(
          Collections.newSetFromMap(new java.util.WeakHashMap<byte[], Boolean>()));
  /**
   * Guards session-key lifetime. Chat/acquire hold the read side for the whole request; {@link
   * #close()} takes the write side before zeroing keys, so an in-flight request can never encrypt
   * with a zeroed key. This mirrors Go's {@code closeMu} and extends the typed {@link
   * Client#closeLock} protection to the {@link CmaasInterceptor}/{@link CmaasJsonClient} paths.
   */
  private final java.util.concurrent.locks.ReentrantReadWriteLock lifecycleLock =
      new java.util.concurrent.locks.ReentrantReadWriteLock();

  private volatile boolean closed;
  private final StreamExecutor streamExecutor = new StreamExecutor();
  private final java.util.concurrent.ThreadPoolExecutor reportExecutor = newReportExecutor();
  /**
   * Open SSE streams. Interrupts do not unblock a worker parked in {@code readLine()} on an OkHttp
   * socket, so {@link #close()} must force-close these to let stream workers exit (Go gets this for
   * free from context cancellation tearing down the connection).
   */
  private final java.util.Set<HttpGateway.StreamResponse> openStreams =
      java.util.concurrent.ConcurrentHashMap.newKeySet();

  private final java.util.Set<java.io.Closeable> interceptedResponses =
      java.util.concurrent.ConcurrentHashMap.newKeySet();

  void registerResponse(java.io.Closeable response) throws IOException {
    interceptedResponses.add(response);
    if (closed) {
      response.close();
      throw new IOException("manager is closed");
    }
  }

  void deregisterResponse(java.io.Closeable response) {
    interceptedResponses.remove(response);
  }

  /** One report per logical JSON/interceptor call, including the final recovery attempt. */
  final class RequestReport {
    private final String model;
    private final ChatCompletionRequest request;
    private final ChatCompletion completion = new ChatCompletion();
    private boolean finished;

    RequestReport(String model, List<Message> messages) {
      this.model = model;
      this.request = new ChatCompletionRequest().setMessages(messages);
    }

    synchronized void session(Session session) {
      if (!finished) completion.setAttestation(session.attestation);
    }

    synchronized void requestId(String id) {
      if (!finished && id != null && !id.isEmpty()) completion.setRequestId(id);
    }

    synchronized void frame(com.google.gson.JsonObject frame) {
      com.google.gson.JsonElement id = frame.get("request_id");
      if (id != null && id.isJsonPrimitive()) requestId(id.getAsString());
    }

    synchronized void finish(Throwable error) {
      if (finished) return;
      finished = true;
      if (reportWriter != null) {
        synchronized (reportWriter) {
          if (!reportsClosed) {
            Report.writeTransparencyReport(
                reportWriter,
                verifier.getTeeVerifiers(),
                model,
                true,
                noPromptInTransparencyReport,
                request,
                completion,
                error);
          }
        }
      }
    }
  }

  void registerStream(HttpGateway.StreamResponse stream) {
    openStreams.add(stream);
    if (closed) {
      // close() already ran closeOpenStreams(): a stream registered after that (e.g. a worker
      // mid-recovery) would never be force-closed and could park forever in readLine().
      openStreams.remove(stream);
      try {
        stream.close();
      } catch (RuntimeException ignored) {
        // ignore
      }
    }
  }

  void deregisterStream(HttpGateway.StreamResponse stream) {
    openStreams.remove(stream);
  }

  /** Number of streams currently in the open-stream registry (test hook). */
  int openStreamCount() {
    return openStreams.size() + interceptedResponses.size();
  }

  /** Force-closes all open SSE streams, unblocking workers parked in {@code readLine()}. */
  private void closeOpenStreams() {
    for (java.io.Closeable response : interceptedResponses) {
      try {
        response.close();
      } catch (IOException ignored) {
        // Continue cancelling other calls.
      }
    }
    for (HttpGateway.StreamResponse stream : openStreams) {
      try {
        stream.close();
      } catch (RuntimeException ignored) {
        // Best-effort shutdown; keep closing the rest.
      }
    }
    openStreams.clear();
  }

  private SessionManager(
      OkHttpClient gatewayBase,
      String baseEndpoint,
      String apiKey,
      Headers gatewayExtraHeaders,
      Negotiation.KeyNegotiationVerifier verifier,
      Report.ReportWriter reportWriter,
      boolean noPromptInTransparencyReport,
      int sessionsPerModel,
      Duration sessionTtl,
      int shortSessionShards,
      int affinityLongRequestTokens,
      int affinityHashWindowTokens) {
    this.gatewayBase = gatewayBase;
    this.baseEndpoint = baseEndpoint;
    this.apiKey = apiKey;
    this.gatewayExtraHeaders = gatewayExtraHeaders;
    this.verifier = verifier;
    this.reportWriter = reportWriter;
    this.noPromptInTransparencyReport = noPromptInTransparencyReport;
    this.sessionsPerModel = sessionsPerModel;
    this.sessionTtl = sessionTtl;
    this.shortSessionShards = shortSessionShards;
    this.affinityLongRequestTokens = affinityLongRequestTokens;
    this.affinityHashWindowTokens = affinityHashWindowTokens;
    this.maxRetries = DEFAULT_MANAGER_RECOVERY_TRIES;
  }

  /** Builds a SessionManager. The endpoint must be HTTP; WebSocket transport is out of scope. */
  static SessionManager create(Options opts) {
    if (opts == null) {
      throw new ValidationException("options are required");
    }
    if (isEmpty(opts.getApiKey())) {
      throw new ValidationException("API key is required");
    }
    String endpoint = opts.resolveEndpoint();
    if (!ModelRoute.isHttpEndpoint(endpoint)) {
      throw new ValidationException("manager requires an HTTP endpoint (http:// or https://)");
    }

    Headers gatewayExtraHeaders = Client.resolveGatewayExtraHeaders(opts.getGatewayExtraHeaders());
    PubKeyCache pubKeyCache = Client.createPubKeyCache(opts.getPubKeyCacheTtl());
    OkHttpClient baseClient =
        opts.getHttpClient() != null
            ? opts.getHttpClient()
            : CmaasHttpClientFactory.getOkHttpClient();

    Report.ReportWriter reportWriter = null;
    if (!opts.isDisableTransparencyReport()) {
      String reportDir = opts.getTransparencyReportDir();
      if (isEmpty(reportDir)) {
        reportDir = Report.defaultReportDir();
      }
      if (!isEmpty(reportDir)) {
        reportWriter = new Report.ReportWriter(reportDir);
      }
    }

    Map<String, TranslogService> transparencyServices = Client.newTransparencyServices(opts);
    Map<String, AttestationVerifier.TeeVerifier> teeVerifiers = new LinkedHashMap<>();
    teeVerifiers.put(
        "TDX",
        new AttestationVerifier.TdxVerifier(new QuoteVerifier(opts.getPccsUrl(), baseClient)));
    Negotiation.KeyNegotiationVerifier verifier =
        new Negotiation.KeyNegotiationVerifier(
            pubKeyCache, teeVerifiers, transparencyServices, opts.isAllowAttestationFallback());

    int sessionsPerModel =
        opts.getSessionsPerModel() > 0 ? opts.getSessionsPerModel() : DEFAULT_SESSIONS_PER_MODEL;
    Duration sessionTtl =
        opts.getSessionTtl() != null
                && !opts.getSessionTtl().isZero()
                && !opts.getSessionTtl().isNegative()
            ? opts.getSessionTtl()
            : DEFAULT_SESSION_TTL;
    int longRequestTokens =
        opts.getAffinityLongRequestTokens() > 0
            ? opts.getAffinityLongRequestTokens()
            : Affinity.DEFAULT_AFFINITY_LONG_REQUEST_TOKENS;
    int hashWindowTokens =
        opts.getAffinityHashWindowTokens() > 0
            ? opts.getAffinityHashWindowTokens()
            : Affinity.DEFAULT_AFFINITY_HASH_WINDOW_TOKENS;
    int shortSessionShards =
        opts.getShortSessionShards() > 0
            ? opts.getShortSessionShards()
            : DEFAULT_SHORT_SESSION_SHARDS;

    SessionManager manager =
        new SessionManager(
            HttpGateway.gatewayClient(baseClient),
            endpoint,
            opts.getApiKey(),
            gatewayExtraHeaders,
            verifier,
            reportWriter,
            opts.isNoPromptInTransparencyReport(),
            sessionsPerModel,
            sessionTtl,
            shortSessionShards,
            longRequestTokens,
            hashWindowTokens);
    return manager;
  }

  private static boolean isEmpty(String value) {
    return value == null || value.isEmpty();
  }

  /** One negotiated gateway session. */
  public static final class Session {
    final String id;
    final byte[] key;
    final String keyId;
    final AttestationResult attestation;
    final String model;
    final Instant createdAt;

    Session(
        String id,
        byte[] key,
        String keyId,
        AttestationResult attestation,
        String model,
        Instant createdAt) {
      this.id = id;
      this.key = key;
      this.keyId = keyId;
      this.attestation = attestation;
      this.model = model;
      this.createdAt = createdAt;
    }

    public String getId() {
      return id;
    }

    public String getKeyId() {
      return keyId;
    }

    public AttestationResult getAttestation() {
      return attestation;
    }

    public String getModel() {
      return model;
    }

    public Instant getCreatedAt() {
      return createdAt;
    }
  }

  private static final class SessionEntry {
    final String base;
    String sessionId;
    Session session;
    volatile long expiresAtMillis;

    SessionEntry(String base, String sessionId, Session session, long expiresAtMillis) {
      this.base = base;
      this.sessionId = sessionId;
      this.session = session;
      this.expiresAtMillis = expiresAtMillis;
    }
  }

  private static final class NegotiationCall {
    final String sessionId;
    final CountDownLatch done = new CountDownLatch(1);
    volatile Throwable error;

    NegotiationCall(String sessionId) {
      this.sessionId = sessionId;
    }
  }

  private static final class ModelState {
    final String model;
    final ModelRoute route;
    final String endpoint;
    final int cap;
    final Duration ttl;

    final ReentrantLock lock = new ReentrantLock();
    final LinkedHashMap<String, SessionEntry> sessions =
        new LinkedHashMap<String, SessionEntry>(16, 0.75f, true) {
          @Override
          protected boolean removeEldestEntry(Map.Entry<String, SessionEntry> eldest) {
            return size() > cap;
          }
        };
    final Map<String, NegotiationCall> inflight = new LinkedHashMap<>();
    int refs;

    ModelState(String model, ModelRoute route, String endpoint, int cap, Duration ttl) {
      this.model = model;
      this.route = route;
      this.endpoint = endpoint;
      this.cap = cap;
      this.ttl = ttl;
    }
  }

  /** Resolves affinity, picks or negotiates the session, and performs inference with recovery. */
  public ChatCompletion chat(String model, Headers headers, ChatCompletionRequest req) {
    validateChatArgs(model, req);
    lifecycleLock.readLock().lock();
    try {
      ModelState state = acquireModelState(model);
      try {
        String affinity =
            Affinity.resolveAffinity(
                headers,
                req.getMessages(),
                req.getTools(),
                affinityLongRequestTokens,
                affinityHashWindowTokens);
        if (Affinity.isRandomAffinity(affinity, headers)) {
          affinity = Affinity.randomShortShardAffinity(shortSessionShards);
        }
        return stateChatAndReport(model, state, model + "\u0000" + affinity, req);
      } finally {
        releaseModelState(model, state);
      }
    } finally {
      lifecycleLock.readLock().unlock();
    }
  }

  private static void validateChatArgs(String model, ChatCompletionRequest req) {
    if (req == null) {
      throw new ValidationException("request is required");
    }
    if (req.getMessages() == null || req.getMessages().isEmpty()) {
      throw new ValidationException("messages are required");
    }
    if (isEmpty(model)) {
      throw new ValidationException("model is required");
    }
  }

  private ChatCompletion stateChatAndReport(
      String model, ModelState state, String base, ChatCompletionRequest req) {
    if (closed) {
      throw CmaasErrors.of("manager is closed");
    }
    ChatCompletion completion;
    try {
      completion = stateChat(state, base, sessionIdFromBase(base), req);
    } catch (InferenceFailure f) {
      if (reportWriter != null) {
        ChatCompletion errorCompletion = new ChatCompletion();
        errorCompletion.setAttestation(f.attestation());
        Report.writeTransparencyReport(
            reportWriter,
            verifier.getTeeVerifiers(),
            model,
            true,
            noPromptInTransparencyReport,
            req,
            errorCompletion,
            f.userError());
      }
      throw f.userError();
    } catch (RuntimeException e) {
      if (reportWriter != null) {
        Report.writeTransparencyReport(
            reportWriter,
            verifier.getTeeVerifiers(),
            model,
            true,
            noPromptInTransparencyReport,
            req,
            null,
            e);
      }
      throw e;
    }
    if (reportWriter != null) {
      scheduleReport(model, req, completion);
    }
    return completion;
  }

  private void scheduleReport(String model, ChatCompletionRequest req, ChatCompletion completion) {
    if (completion != null && completion.hasStreamHandle()) {
      Runnable task =
          () -> {
            try {
              completion.awaitStreamDone();
              Report.writeTransparencyReport(
                  reportWriter,
                  verifier.getTeeVerifiers(),
                  model,
                  true,
                  noPromptInTransparencyReport,
                  req,
                  completion,
                  completion.getError());
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            }
          };
      try {
        reportExecutor.execute(task);
      } catch (java.util.concurrent.RejectedExecutionException e) {
        // best-effort report: drop under overload
      }
    } else {
      Report.writeTransparencyReport(
          reportWriter,
          verifier.getTeeVerifiers(),
          model,
          true,
          noPromptInTransparencyReport,
          req,
          completion,
          null);
    }
  }

  /** Total cached sessions across all model pools. */
  int totalSessions() {
    int total = 0;
    mu.lock();
    try {
      for (ModelState state : models.values()) {
        state.lock.lock();
        try {
          total += state.sessions.size();
        } finally {
          state.lock.unlock();
        }
      }
    } finally {
      mu.unlock();
    }
    return total;
  }

  int modelCount() {
    mu.lock();
    try {
      return models.size();
    } finally {
      mu.unlock();
    }
  }

  /** Returns the sorted list of models that have received at least one request. */
  public List<String> models() {
    mu.lock();
    try {
      List<String> result = new ArrayList<>(models.keySet());
      Collections.sort(result);
      return result;
    } finally {
      mu.unlock();
    }
  }

  /** Rejects new requests, cancels in-flight streams, then drops all cached sessions. */
  @Override
  public void close() {
    streamExecutor.cancelAll();
    mu.lock();
    try {
      if (closed) {
        return;
      }
      closed = true;
    } finally {
      mu.unlock();
    }

    closeOpenStreams();
    // In-flight streams run on streamExecutor: drain them before session keys
    // are zeroed. Streams legitimately outlast a single poll timeout, so keep
    // polling until drained (or interrupted).
    streamExecutor.shutdown();
    streamExecutor.awaitTermination();

    // Wait for every in-flight chat()/acquire() reader to finish before zeroing key material,
    // so no request can encrypt with a zeroed key (mirrors Go's closeMu write lock).
    lifecycleLock.writeLock().lock();
    try {
      synchronized (sessionKeys) {
        for (byte[] key : sessionKeys) {
          Arrays.fill(key, (byte) 0);
        }
        sessionKeys.clear();
      }
      mu.lock();
      try {
        for (ModelState state : models.values()) {
          state.lock.lock();
          try {
            state.sessions.clear();
          } finally {
            state.lock.unlock();
          }
        }
        models.clear();
      } finally {
        mu.unlock();
      }
    } finally {
      lifecycleLock.writeLock().unlock();
    }

    reportExecutor.shutdown();
    awaitTermination(reportExecutor);
    if (reportWriter != null) {
      synchronized (reportWriter) {
        reportsClosed = true;
        reportWriter.close();
      }
    }
  }

  private static void awaitTermination(java.util.concurrent.ExecutorService executor) {
    try {
      while (!executor.awaitTermination(1, java.util.concurrent.TimeUnit.MINUTES)) {
        // keep polling; long streams outlast a single window
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private ModelState acquireModelState(String model) {
    mu.lock();
    try {
      ModelState state = models.get(model);
      if (state != null) {
        state.refs++;
        return state;
      }
      ModelRoute route = ModelRoute.routeForModel(model);
      String endpoint = ModelRoute.httpEndpointForRoute(baseEndpoint, route);
      state = new ModelState(model, route, endpoint, sessionsPerModel, sessionTtl);
      state.refs = 1;
      models.put(model, state);
      return state;
    } finally {
      mu.unlock();
    }
  }

  private void releaseModelState(String model, ModelState state) {
    mu.lock();
    try {
      if (models.get(model) != state) {
        return;
      }
      state.refs--;
      if (state.refs != 0) {
        return;
      }
      state.lock.lock();
      try {
        if (state.sessions.isEmpty() && state.inflight.isEmpty()) {
          models.remove(model);
        }
      } finally {
        state.lock.unlock();
      }
    } finally {
      mu.unlock();
    }
  }

  private void retainModelState(ModelState state) {
    mu.lock();
    try {
      state.refs++;
    } finally {
      mu.unlock();
    }
  }

  // ------------------------------------------------------------------
  // Public session lifecycle (for the OkHttp CmaasInterceptor)
  // ------------------------------------------------------------------

  /** Acquired session + the internal state/ref the caller must release. */
  public static final class SessionHolder {
    private final ModelState state;
    private final String base;
    private Session session;

    SessionHolder(ModelState state, String base, Session session) {
      this.state = state;
      this.base = base;
      this.session = session;
    }

    public Session session() {
      return session;
    }

    SessionHolder copy() {
      return new SessionHolder(state, base, session);
    }

    /** Per-model gateway endpoint for the inference POST (test/JSON-client use). */
    String endpoint() {
      return state.endpoint;
    }
  }

  /**
   * Resolves affinity and acquires a (possibly cached) session for a model, negotiating if needed.
   * The caller must release the holder when done. Reuses the full SessionManager (affinity,
   * singleflight negotiation, LRU/TTL, attestation verification) — the network inference call
   * itself is the caller's responsibility (e.g. an OkHttp chain).
   */
  public SessionHolder acquire(
      String model, Headers headers, List<Message> messages, List<ToolFunction> tools) {
    if (isEmpty(model)) {
      throw new ValidationException("model is required");
    }
    // The read side stays held until release(holder): the adapter is encrypting with the session
    // key for the whole request, so close() must wait for it before zeroing keys. Check `closed`
    // only after acquiring the lock so acquire() cannot pass the check, lose a race to close(), and
    // then create a fresh session after close() has already cleared the manager.
    lifecycleLock.readLock().lock();
    ModelState state = null;
    try {
      if (closed) {
        throw CmaasErrors.of("manager is closed");
      }
      state = acquireModelState(model);
      String affinity =
          Affinity.resolveAffinity(
              headers, messages, tools, affinityLongRequestTokens, affinityHashWindowTokens);
      if (Affinity.isRandomAffinity(affinity, headers)) {
        affinity = Affinity.randomShortShardAffinity(shortSessionShards);
      }
      String base = model + "\u0000" + affinity;
      Session session = sessionForRequest(state, base, sessionIdFromBase(base));
      return new SessionHolder(state, base, session);
    } catch (RuntimeException e) {
      if (state != null) {
        releaseModelState(model, state);
      }
      lifecycleLock.readLock().unlock();
      throw e;
    }
  }

  /**
   * Refreshes the session after a recoverable failure (SessionKeyUnavailable). The first recovery
   * rekeys the failed session's own id; later recoveries switch to a fresh random id. Mutates and
   * returns the holder's session.
   */
  public Session refresh(SessionHolder holder, Session failed, int recovery) {
    Session fresh =
        refreshSession(
            holder.state, holder.base, recoveryTarget(holder.base, failed, recovery), failed);
    holder.session = fresh;
    return fresh;
  }

  /** Drops a session that failed irrecoverably so the next request re-negotiates. */
  public void invalidate(SessionHolder holder, Session failed) {
    invalidateIfStill(holder.state, holder.base, failed);
  }

  /**
   * Keeps the holder's model state registered past {@link #release}. Manual drivers hold a session
   * handle after the acquire scope ends; recovery rekeys through the holder's state, so that state
   * must still be the one in the pool.
   */
  void retain(SessionHolder holder) {
    if (holder != null && holder.state != null) {
      retainModelState(holder.state);
    }
  }

  /** Releases a reference taken by {@link #retain}. */
  void releaseRetained(SessionHolder holder) {
    if (holder != null && holder.state != null) {
      releaseModelState(holder.state.model, holder.state);
    }
  }

  /** Releases the per-model reference acquired by {@link #acquire}. */
  public void release(SessionHolder holder) {
    if (holder == null || holder.state == null) {
      return;
    }
    try {
      releaseModelState(holder.state.model, holder.state);
    } finally {
      lifecycleLock.readLock().unlock();
    }
  }

  /** The recovery budget for recoverable session errors. */
  public int maxRetries() {
    return maxRetries;
  }

  /** Pre-populates the verified-public-key cache (test helper, mirrors Client's). */
  void addPubKeyCacheForTest(String pubKeyPem, java.time.Instant verifiedAt) {
    verifier.putPubKeyCacheForTest(pubKeyPem, verifiedAt);
  }

  // --- accessors for the JSON client ---
  String apiKey() {
    return apiKey;
  }

  /** Transport baseline bound to this manager, shared by its gateway and PCCS requests. */
  OkHttpClient gatewayBase() {
    return gatewayBase;
  }

  Headers gatewayExtraHeaders() {
    return gatewayExtraHeaders;
  }

  private static java.util.concurrent.ThreadPoolExecutor newReportExecutor() {
    java.util.concurrent.ThreadPoolExecutor pool =
        new java.util.concurrent.ThreadPoolExecutor(
            2,
            4,
            60L,
            java.util.concurrent.TimeUnit.SECONDS,
            new java.util.concurrent.ArrayBlockingQueue<Runnable>(64),
            r -> {
              Thread t = new Thread(r, "cmaas-manager-report");
              t.setDaemon(true);
              return t;
            },
            new java.util.concurrent.ThreadPoolExecutor.AbortPolicy());
    pool.allowCoreThreadTimeOut(true);
    return pool;
  }

  // ------------------------------------------------------------------
  // Session cache and negotiation
  // ------------------------------------------------------------------

  private Session sessionForRequest(ModelState state, String base, String sessionId) {
    state.lock.lock();
    try {
      SessionEntry entry = lookupLocked(state, base);
      if (entry != null) {
        return entry.session;
      }
    } finally {
      state.lock.unlock();
    }
    return negotiateFor(state, base, sessionId, true, null);
  }

  private Session negotiateFor(
      ModelState state, String base, String target, boolean anySession, Session failed) {
    int leaderTimeoutRetries = 0;
    while (true) {
      state.lock.lock();
      SessionEntry entry = lookupLocked(state, base);
      if (entry != null && entry.session != failed) {
        boolean firstRecovery = failed != null && target.equals(failed.getId());
        if (anySession || entry.sessionId.equals(target) || firstRecovery) {
          Session session = entry.session;
          state.lock.unlock();
          return session;
        }
      }
      if (failed != null) {
        invalidateIfStillLocked(state, base, failed);
      }
      NegotiationCall call = state.inflight.get(base);
      if (call != null) {
        state.lock.unlock();
        boolean finished;
        try {
          finished =
              call.done.await(
                  negotiationWaitTimeoutMs(), java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          throw CmaasErrors.of("interrupted while waiting for session negotiation");
        }
        if (!finished) {
          // The leader outlived its own connect+read budget (stalled gateway, dead thread).
          // Retry as a new leader, bounded, instead of parking forever.
          if (leaderTimeoutRetries < MAX_LEADER_TIMEOUT_RETRIES) {
            leaderTimeoutRetries++;
            continue;
          }
          throw CmaasErrors.of("timed out waiting for session negotiation leader");
        }
        if (call.error != null) {
          // A transient negotiation timeout should not poison all
          // concurrent waiters: retry (become a new leader) instead of
          // failing, bounded so a permanently-stalled gateway cannot
          // loop forever. Mirrors Go's leader-canceled retry path.
          if (isTransientNegotiationTimeout(call.error)
              && leaderTimeoutRetries < MAX_LEADER_TIMEOUT_RETRIES) {
            leaderTimeoutRetries++;
            continue;
          }
          if (!target.equals(call.sessionId)) {
            continue;
          }
          throw asRuntime(call.error);
        }
        continue;
      }
      NegotiationCall newCall = new NegotiationCall(target);
      state.inflight.put(base, newCall);
      state.lock.unlock();

      Session session = null;
      RuntimeException error = null;
      try {
        session = negotiate(state, target);
      } catch (RuntimeException e) {
        error = e;
      }

      state.lock.lock();
      try {
        state.inflight.remove(base);
        if (error == null) {
          storeLocked(state, base, target, session);
        }
        newCall.error = error;
        newCall.done.countDown();
      } finally {
        state.lock.unlock();
      }
      if (error != null) {
        throw error;
      }
      return session;
    }
  }

  private Session refreshSession(ModelState state, String base, String target, Session failed) {
    return negotiateFor(state, base, target, false, failed);
  }

  private SessionEntry lookupLocked(ModelState state, String base) {
    SessionEntry entry = state.sessions.get(base);
    if (entry == null) {
      return null;
    }
    if (System.currentTimeMillis() > entry.expiresAtMillis) {
      state.sessions.remove(base);
      return null;
    }
    entry.expiresAtMillis = System.currentTimeMillis() + state.ttl.toMillis();
    return entry;
  }

  private void storeLocked(ModelState state, String base, String sessionId, Session session) {
    SessionEntry existing = state.sessions.get(base);
    if (existing != null) {
      existing.sessionId = sessionId;
      existing.session = session;
      existing.expiresAtMillis = System.currentTimeMillis() + state.ttl.toMillis();
      return;
    }
    SessionEntry entry =
        new SessionEntry(
            base, sessionId, session, System.currentTimeMillis() + state.ttl.toMillis());
    state.sessions.put(base, entry);
  }

  private void invalidateIfStill(ModelState state, String base, Session session) {
    state.lock.lock();
    try {
      invalidateIfStillLocked(state, base, session);
    } finally {
      state.lock.unlock();
    }
  }

  private void invalidateIfStillLocked(ModelState state, String base, Session session) {
    SessionEntry entry = state.sessions.get(base);
    if (entry != null && entry.session == session) {
      state.sessions.remove(base);
    }
  }

  /**
   * Upper bound a waiter waits for the negotiation leader. The leader's own request is bounded by
   * connect + read timeouts; waiters get double that plus margin before taking over.
   */
  private long negotiationWaitTimeoutMs() {
    return 2L * (negotiationTimeoutMs + HttpGateway.DEFAULT_CONNECT_TIMEOUT_MS) + 5_000L;
  }

  private Session negotiate(ModelState state, String sessionId) {
    Negotiation.KeyNegotiationRequest request =
        Negotiation.buildKeyNegotiationRequest(state.route, state.model);
    HttpGateway.GatewayHttpResponse response =
        HttpGateway.post(
            gatewayBase,
            state.endpoint,
            apiKey,
            sessionId,
            gatewayExtraHeaders,
            HttpGateway.requestFromMessage(request.message),
            HttpGateway.DEFAULT_CONNECT_TIMEOUT_MS,
            negotiationTimeoutMs);
    KeyPair keyPair = request.clientKeyPair;
    Negotiation.KeyNegotiationResult result;
    try {
      result =
          verifier.finishKeyNegotiation(
              (ECPrivateKey) keyPair.getPrivate(), request.clientPublicKey, response.output);
    } catch (RuntimeException e) {
      throw CmaasErrors.withRequestId(e, response.requestId);
    }
    if (result.output.getSessionKeyId() == null || result.output.getSessionKeyId().isEmpty()) {
      Arrays.fill(result.sessionKey, (byte) 0);
      throw CmaasErrors.withRequestId(
          CmaasErrors.of("missing session_key_id in key negotiation response"), response.requestId);
    }
    sessionKeys.add(result.sessionKey);
    return new Session(
        sessionId,
        result.sessionKey,
        result.output.getSessionKeyId(),
        result.attestation,
        state.model,
        Instant.now());
  }

  // ------------------------------------------------------------------
  // Inference
  // ------------------------------------------------------------------

  private ChatCompletion stateChat(
      ModelState state, String base, String sessionId, ChatCompletionRequest req) {
    Session session = sessionForRequest(state, base, sessionId);
    if (req.isStream()) {
      try {
        return performInferenceStream(state, base, session, req);
      } catch (RuntimeException e) {
        // Stream-open failure: keep the attestation for the transparency report, same as the
        // non-stream failure path below.
        throw new InferenceFailure(e, session.attestation);
      }
    }

    ChatCompletion completion = null;
    RuntimeException lastError = null;
    int attempt = 0;
    Session current = session;
    while (true) {
      try {
        completion = performInference(state, current, req);
        lastError = null;
        break;
      } catch (RuntimeException e) {
        lastError = e;
        if (attempt >= maxRetries || !CmaasErrors.isRecoverableSessionError(e)) {
          break;
        }
        Session recovered =
            refreshSession(state, base, recoveryTarget(base, current, attempt), current);
        current = recovered;
        attempt++;
      }
    }
    if (lastError != null) {
      if (CmaasErrors.isRecoverableSessionError(lastError)) {
        invalidateIfStill(state, base, current);
      }
      // Keep the session attestation attached so the failure report retains the proof
      // material (Go: httpCompletionForError(session, err)).
      throw new InferenceFailure(lastError, current.attestation);
    }
    if (completion.getAttestation() == null) {
      completion.setAttestation(current.attestation);
    }
    return completion;
  }

  private ChatCompletion performInference(
      ModelState state, Session session, ChatCompletionRequest req) {
    DashScopeMessage inferRequest =
        Inference.buildInferenceRequest(session.key, session.keyId, state.model, state.route, req);
    HttpGateway.GatewayHttpResponse response;
    try {
      response =
          HttpGateway.post(
              gatewayBase,
              state.endpoint,
              apiKey,
              session.id,
              gatewayExtraHeaders,
              HttpGateway.requestFromMessage(inferRequest));
    } catch (RuntimeException e) {
      throw (RuntimeException) HttpGateway.decryptGatewayError(e, session.key);
    }
    DashScopeMessage message = HttpGateway.messageFromGatewayResponse(response);
    if (Inference.isErrorResponse(message)) {
      throw CmaasErrors.withRequestId(
          Inference.responseError(message, session.key), response.requestId);
    }
    Inference.ParsedInference parsed;
    try {
      parsed = Inference.parseInferenceResponse(message);
    } catch (RuntimeException e) {
      throw CmaasErrors.withRequestId(e, response.requestId);
    }
    ChatCompletion completion;
    try {
      completion =
          Inference.completionFromInferenceResponse(
              parsed.output, parsed.usage, session.key, session.attestation);
    } catch (RuntimeException e) {
      throw CmaasErrors.withRequestId(e, response.requestId);
    }
    completion.setRequestId(response.requestId);
    return completion;
  }

  private ChatCompletion performInferenceStream(
      ModelState state, String base, Session session, ChatCompletionRequest req) {
    ChatCompletionRequest source = Inference.cloneRequest(req);
    if (source.getStreamOptions() == null) {
      source.setStreamOptions(ChatCompletionStreamOptions.builder().includeUsage(true).build());
    }

    HttpSessionState[] holder = new HttpSessionState[1];
    holder[0] = openStreamWithRecovery(state, base, session, source);
    if (holder[0] == null) {
      throw CmaasErrors.of("failed to open inference stream");
    }

    ChatCompletion completion = new ChatCompletion();
    completion.markStreamHandle();
    completion.setRequestId(holder[0].requestId);
    completion.setInitialRequestId(holder[0].requestId);
    completion.setAttestation(holder[0].session.attestation);
    completion.setReportMessages(source.getMessages());

    retainModelState(state);
    // Start the read-phase recovery counter from the attempts already
    // consumed during stream-open, so the total (open+read) recovery budget
    // matches Go's maxRetries rather than allowing maxRetries per phase.
    int[] attemptHolder = {holder[0].attemptsUsed};
    // Consumer-initiated cancel: close the in-flight stream so a worker parked in readLine()
    // wakes up; the worker observes isStreamCancelled and finishes without an error.
    completion.setStreamCancelHook(
        () -> {
          try {
            holder[0].stream.close();
          } catch (RuntimeException ignored) {
            // ignore
          }
        });
    Runnable cleanup =
        () -> {
          deregisterStream(holder[0].stream);
          try {
            holder[0].stream.close();
          } finally {
            completion.completeStream();
            releaseModelState(state.model, state);
          }
        };
    Runnable worker =
        () -> {
          boolean delivered = false;
          try {
            while (true) {
              if (completion.isStreamCancelled()) {
                return;
              }
              ReadResult readResult;
              try {
                readResult = readStream(holder[0], completion, delivered);
              } catch (RuntimeException e) {
                // Never let an unexpected reader failure escape as a silent "success": the
                // finally below would still signal completion with no error.
                if (!completion.isStreamCancelled()) {
                  completion.setError(e);
                }
                return;
              }
              delivered = readResult.delivered;
              if (readResult.error == null) {
                return;
              }
              boolean retry = readResult.retry;
              RuntimeException readError = readResult.error;
              while (retry && attemptHolder[0] < maxRetries) {
                Session recovered;
                try {
                  recovered =
                      refreshSession(
                          state,
                          base,
                          recoveryTarget(base, holder[0].session, attemptHolder[0]),
                          holder[0].session);
                } catch (RuntimeException e) {
                  if (!completion.isStreamCancelled()) {
                    completion.setError(e);
                  }
                  return;
                }
                attemptHolder[0]++;
                holder[0].session = recovered;
                completion.setAttestation(recovered.attestation);
                try {
                  DashScopeMessage inferRequest =
                      Inference.buildInferenceRequest(
                          recovered.key, recovered.keyId, state.model, state.route, source);
                  HttpGateway.StreamResponse stream =
                      HttpGateway.openStream(
                          gatewayBase,
                          state.endpoint,
                          apiKey,
                          recovered.id,
                          gatewayExtraHeaders,
                          HttpGateway.requestFromMessage(inferRequest));
                  registerStream(stream);
                  // Close the failed stream before swapping: an abandoned SSE response
                  // holds its HTTP connection until the pool is exhausted.
                  deregisterStream(holder[0].stream);
                  try {
                    holder[0].stream.close();
                  } catch (RuntimeException ignored) {
                    // ignore
                  }
                  holder[0].stream = stream;
                  String id = HttpGateway.gatewayRequestId("", stream.headers());
                  if (!id.isEmpty()) {
                    completion.setRequestId(id);
                  }
                  readError = null;
                  break;
                } catch (RuntimeException e) {
                  if (completion.isStreamCancelled()) {
                    return;
                  }
                  readError = (RuntimeException) HttpGateway.decryptGatewayError(e, recovered.key);
                  retry = CmaasErrors.isRecoverableSessionError(readError);
                }
              }
              if (readError != null) {
                if (completion.isStreamCancelled()) {
                  return;
                }
                if (retry && CmaasErrors.isRecoverableSessionError(readError)) {
                  invalidateIfStill(state, base, holder[0].session);
                }
                completion.setError(readError);
                return;
              }
            }
          } finally {
            cleanup.run();
          }
        };
    try {
      java.util.concurrent.Future<?> task =
          streamExecutor.submit(
              worker,
              () -> {
                completion.cancelStream();
                cleanup.run();
              });
      completion.setStreamCancelHook(
          () -> {
            holder[0].stream.close();
            task.cancel(true);
          });
    } catch (RuntimeException e) {
      // Pool saturated or shut down: don't leak the opened stream or the retained state.
      deregisterStream(holder[0].stream);
      try {
        holder[0].stream.close();
      } catch (RuntimeException ignored) {
        // ignore
      }
      releaseModelState(state.model, state);
      throw e;
    }
    return completion;
  }

  private HttpSessionState openStreamWithRecovery(
      ModelState state, String base, Session session, ChatCompletionRequest source) {
    int attempt = 0;
    Session current = session;
    while (true) {
      DashScopeMessage inferRequest =
          Inference.buildInferenceRequest(
              current.key, current.keyId, state.model, state.route, source);
      try {
        HttpGateway.StreamResponse stream =
            HttpGateway.openStream(
                gatewayBase,
                state.endpoint,
                apiKey,
                current.id,
                gatewayExtraHeaders,
                HttpGateway.requestFromMessage(inferRequest));
        registerStream(stream);
        HttpSessionState result = new HttpSessionState();
        result.stream = stream;
        result.session = current;
        result.requestId = HttpGateway.gatewayRequestId("", stream.headers());
        result.attemptsUsed = attempt;
        return result;
      } catch (RuntimeException e) {
        RuntimeException error = (RuntimeException) HttpGateway.decryptGatewayError(e, current.key);
        if (attempt >= maxRetries || !CmaasErrors.isRecoverableSessionError(error)) {
          if (CmaasErrors.isRecoverableSessionError(error)) {
            invalidateIfStill(state, base, current);
          }
          throw error;
        }
        current = refreshSession(state, base, recoveryTarget(base, current, attempt), current);
        attempt++;
      }
    }
  }

  private static final class HttpSessionState {
    HttpGateway.StreamResponse stream;
    Session session;
    String requestId;
    /**
     * Recoveries already consumed during stream-open; the read phase continues from here so the
     * total budget matches maxRetries.
     */
    int attemptsUsed;
  }

  private static final class ReadResult {
    final boolean retry;
    final boolean delivered;
    final RuntimeException error;

    ReadResult(boolean retry, boolean delivered, RuntimeException error) {
      this.retry = retry;
      this.delivered = delivered;
      this.error = error;
    }
  }

  private ReadResult readStream(
      HttpSessionState httpState, ChatCompletion completion, boolean deliveredBefore) {
    boolean delivered = deliveredBefore;
    BufferedReader reader = httpState.stream.reader();
    int httpStatusCode = httpState.stream.response.code();
    try {
      String eventType = "";
      int eventStatusCode = 0;
      String line;
      while ((line = reader.readLine()) != null) {
        if (closed || Thread.currentThread().isInterrupted()) {
          return new ReadResult(false, delivered, CmaasErrors.of("stream canceled"));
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
            return new ReadResult(
                false,
                delivered,
                CmaasErrors.of("failed to parse HTTP stream status: " + CmaasErrors.message(e), e));
          }
          continue;
        }
        if (trimmed.startsWith(":")) {
          continue;
        }
        if (!trimmed.startsWith("data:")) {
          continue;
        }
        String data = trimmed.substring("data:".length()).trim();
        int statusCode = HttpGateway.streamErrorStatus(eventStatusCode, httpStatusCode);
        if ("error".equals(eventType) || statusCode >= 400) {
          Throwable error =
              HttpGateway.streamError(
                  statusCode, data, httpState.stream.headers(), httpState.session.key);
          String errorRequestId = CmaasErrors.requestIdFrom(error);
          if (!delivered && !errorRequestId.isEmpty()) {
            completion.setRequestId(errorRequestId);
          }
          RuntimeException runtime =
              error instanceof RuntimeException
                  ? (RuntimeException) error
                  : CmaasErrors.of(CmaasErrors.message(error), error);
          return new ReadResult(
              !delivered && CmaasErrors.isRecoverableSessionError(error), delivered, runtime);
        }
        if ("[DONE]".equals(data)) {
          return new ReadResult(false, delivered, null);
        }
        HttpGateway.GatewayHttpResponse gatewayResp;
        try {
          gatewayResp = parseStreamData(data);
        } catch (RuntimeException e) {
          return new ReadResult(false, delivered, e);
        }
        // Keep the request id of the attempt that produced the first chunk (mirrors Go).
        if (!delivered && gatewayResp.requestId != null && !gatewayResp.requestId.isEmpty()) {
          completion.setRequestId(gatewayResp.requestId);
        }
        DashScopeMessage message = HttpGateway.messageFromGatewayResponse(gatewayResp);
        Inference.StreamResult result =
            Inference.handleStreamMessage(
                message, httpState.session.key, completion, completion.getChunks());
        if (result.delivered) {
          delivered = true;
        }
        if (result.error != null) {
          RuntimeException runtime =
              result.error instanceof RuntimeException
                  ? (RuntimeException) result.error
                  : CmaasErrors.of(CmaasErrors.message(result.error), result.error);
          return new ReadResult(
              !delivered && CmaasErrors.isRecoverableSessionError(result.error),
              delivered,
              runtime);
        }
        if (result.done) {
          return new ReadResult(false, delivered, null);
        }
      }
      if (httpStatusCode >= 400) {
        return new ReadResult(
            false,
            delivered,
            HttpGateway.gatewayError(
                httpStatusCode,
                HttpGateway.STREAM_ENDED_WITHOUT_ERROR_PAYLOAD.getBytes(StandardCharsets.UTF_8),
                httpState.stream.headers()));
      }
      // Match Go: a stream that ends without [DONE] or a finish chunk is a
      // truncation, not a success, even if some chunks were already delivered.
      return new ReadResult(
          false, delivered, CmaasErrors.of("HTTP stream ended before completion"));
    } catch (IOException e) {
      if (closed) {
        return new ReadResult(false, delivered, CmaasErrors.of("stream canceled"));
      }
      return new ReadResult(
          false,
          delivered,
          CmaasErrors.of("failed to read HTTP stream response: " + CmaasErrors.message(e), e));
    }
  }

  private static HttpGateway.GatewayHttpResponse parseStreamData(String data) {
    HttpGateway.GatewayHttpResponse response;
    try {
      response =
          com.alibaba.dashscope.applications.cmaas.utils.Json.gson()
              .fromJson(data, HttpGateway.GatewayHttpResponse.class);
    } catch (RuntimeException e) {
      throw CmaasErrors.of("failed to parse HTTP stream event: " + CmaasErrors.message(e), e);
    }
    // A frame with neither output nor usage is malformed, not an empty no-op: surface it so a
    // corrupt stream is never mistaken for a clean completion (mirrors Go).
    if (response == null || (response.output == null && response.usage == null)) {
      throw CmaasErrors.of("missing output or usage in HTTP gateway stream event");
    }
    return response;
  }

  private static RuntimeException asRuntime(Throwable error) {
    return error instanceof RuntimeException
        ? (RuntimeException) error
        : CmaasErrors.of(CmaasErrors.message(error), error);
  }

  // ------------------------------------------------------------------
  // Session ID helpers
  // ------------------------------------------------------------------

  static String sessionIdFromBase(String base) {
    String hex = CryptoUtils.toHex(CryptoUtils.sha256(base.getBytes(StandardCharsets.UTF_8)));
    return "cmaas-" + hex.substring(0, 24);
  }

  static String recoveryTarget(String base, Session failed, int recovery) {
    if (recovery == 0) {
      return failed.getId();
    }
    return randomSessionId();
  }

  static String randomSessionId() {
    byte[] bytes = new byte[12];
    new SecureRandom().nextBytes(bytes);
    return "cmaas-" + CryptoUtils.toHex(bytes);
  }
}
