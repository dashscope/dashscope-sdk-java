// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.config.ConfigResolver;
import com.alibaba.dashscope.errors.ApiConnectionException;
import com.alibaba.dashscope.errors.ApiTimeoutException;
import com.alibaba.dashscope.errors.DashScopeException;
import com.alibaba.dashscope.errors.SdkErrorCode;
import com.alibaba.dashscope.shared.EnvNames;
import com.alibaba.dashscope.shared.SdkInfo;
import com.alibaba.dashscope.shared.SdkSession;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Logger;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okhttp3.logging.HttpLoggingInterceptor;

/**
 * HTTP transport for the management (RAM OpenAPI) surface (design §3.1). A sibling of {@code
 * transport/HttpTransport} rather than a subclass: the management gateway signs every request with
 * ACS3-HMAC-SHA256 instead of carrying a Bearer token, and the signed header set must equal the
 * sent set, so header assembly and the retry loop are owned here — no AuthInterceptor /
 * RetryInterceptor.
 *
 * <p>Reads retry transparently (default {@code maxRetries=2}, GET/HEAD only — a retried write could
 * duplicate a billable side effect). One client request id is minted per logical request and reused
 * across attempts; each attempt re-signs with a fresh date/nonce and a freshly resolved credential,
 * so an STS token that expired between attempts is refreshed by the chain.
 */
public final class ManagementTransport implements AutoCloseable {
  private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
  private static final Duration WRITE_TIMEOUT = Duration.ofSeconds(30);

  // Transient statuses eligible for read retries (design §3.1).
  private static final Set<Integer> RETRYABLE_STATUS_CODES =
      new HashSet<>(Arrays.asList(408, 409, 429, 500, 502, 503, 504));
  private static final long INITIAL_BACKOFF_MS = 500;
  private static final long MAX_BACKOFF_MS = 8000;
  private static final double JITTER_RATIO = 0.25;

  private static final String USER_AGENT =
      "dashscope-sdk-java/"
          + SdkInfo.VERSION
          + "; java/"
          + System.getProperty("java.version")
          + "; platform/"
          + System.getProperty("os.name")
          + "; processor/"
          + System.getProperty("os.arch");

  private final String scheme;
  private final String host;
  private final CredentialProvider credentials;
  private final Acs3Signer signer;
  private final int maxRetries;
  private final boolean raiseOnError;
  private final OkHttpClient client;
  private final boolean ownsClient;
  private final Sleeper sleeper;

  /** Sleep seam so retry tests can record backoffs without waiting them out. */
  @FunctionalInterface
  interface Sleeper {
    void sleep(long millis) throws InterruptedException;
  }

  public ManagementTransport(
      String endpoint,
      CredentialProvider credentials,
      Duration timeout,
      int maxRetries,
      boolean raiseOnError,
      OkHttpClient httpClient) {
    this(endpoint, credentials, timeout, maxRetries, raiseOnError, httpClient, Thread::sleep);
  }

  ManagementTransport(
      String endpoint,
      CredentialProvider credentials,
      Duration timeout,
      int maxRetries,
      boolean raiseOnError,
      OkHttpClient httpClient,
      Sleeper sleeper) {
    String[] parsed = parseEndpoint(endpoint);
    this.scheme = parsed[0];
    this.host = parsed[1];
    this.credentials = credentials;
    this.signer = new Acs3Signer();
    this.maxRetries = Math.max(maxRetries, 0);
    this.raiseOnError = raiseOnError;
    this.sleeper = sleeper;
    if (httpClient != null) {
      // Derive from the injected client: the derivation shares the caller's connection pool and
      // dispatcher (lifecycle stays with the caller). An injected client keeps its own timeout
      // unless the caller set one explicitly here.
      OkHttpClient.Builder builder =
          httpClient.newBuilder().followRedirects(false).followSslRedirects(false);
      if (timeout != null) {
        builder.readTimeout(timeout).callTimeout(timeout);
      }
      this.client = builder.addInterceptor(loggingInterceptor()).build();
      this.ownsClient = false;
    } else {
      Duration effective = timeout != null ? timeout : ConfigResolver.DEFAULT_TIMEOUT;
      this.client =
          new OkHttpClient.Builder()
              .connectTimeout(CONNECT_TIMEOUT)
              .writeTimeout(WRITE_TIMEOUT)
              .readTimeout(effective)
              .callTimeout(effective)
              .followRedirects(false)
              .followSslRedirects(false)
              .retryOnConnectionFailure(true)
              .addInterceptor(loggingInterceptor())
              .build();
      this.ownsClient = true;
    }
  }

  /** Split an endpoint into {scheme, host[:port]}; a bare host defaults to https. */
  private static String[] parseEndpoint(String endpoint) {
    if (endpoint == null || endpoint.trim().isEmpty()) {
      throw new IllegalArgumentException("endpoint must not be blank");
    }
    String trimmed = endpoint.trim();
    while (trimmed.endsWith("/")) {
      trimmed = trimmed.substring(0, trimmed.length() - 1);
    }
    String scheme = "https";
    if (trimmed.startsWith("http://")) {
      scheme = "http";
      trimmed = trimmed.substring("http://".length());
    } else if (trimmed.startsWith("https://")) {
      trimmed = trimmed.substring("https://".length());
    }
    if (trimmed.isEmpty() || trimmed.indexOf('/') >= 0) {
      throw new IllegalArgumentException("endpoint must be a host[:port], got: " + endpoint);
    }
    return new String[] {scheme, trimmed};
  }

  /** Sharing constructor for withOptions()-derived transports: same underlying pool. */
  private ManagementTransport(
      String scheme,
      String host,
      CredentialProvider credentials,
      int maxRetries,
      boolean raiseOnError,
      OkHttpClient shared,
      Duration timeout,
      Sleeper sleeper) {
    this.scheme = scheme;
    this.host = host;
    this.credentials = credentials;
    this.signer = new Acs3Signer();
    this.maxRetries = Math.max(maxRetries, 0);
    this.raiseOnError = raiseOnError;
    this.sleeper = sleeper;
    OkHttpClient.Builder builder =
        shared.newBuilder().followRedirects(false).followSslRedirects(false);
    if (timeout != null) {
      builder.readTimeout(timeout).callTimeout(timeout);
    }
    this.client = builder.build();
    this.ownsClient = false;
  }

  /**
   * Derive a transport reusing this one's connection pool (design §1 withOptions) — unless the
   * override injects a different {@link OkHttpClient}, which is honored by deriving from it.
   */
  public ManagementTransport derive(
      String endpoint,
      CredentialProvider credentials,
      Duration timeout,
      int maxRetries,
      boolean raiseOnError,
      OkHttpClient injected) {
    if (injected != null && injected != client) {
      return new ManagementTransport(
          endpoint, credentials, timeout, maxRetries, raiseOnError, injected, sleeper);
    }
    // Always share: a derived transport never owns the client, and the owner's close() governs
    // the pool — derived transports must not outlive their owner either way.
    String[] parsed = parseEndpoint(endpoint);
    return new ManagementTransport(
        parsed[0], parsed[1], credentials, maxRetries, raiseOnError, client, timeout, sleeper);
  }

  public String host() {
    return host;
  }

  /**
   * 2.x-parity network logging (DASHSCOPE_NETWORK_LOGGING_LEVEL, default NONE). Every logged line
   * passes {@link Redaction#redactText} so {@code sk-} API key values never reach the log, and the
   * signing headers are redacted outright.
   */
  private static HttpLoggingInterceptor loggingInterceptor() {
    Logger logger = Logger.getLogger("com.alibaba.dashscope.management.transport");
    HttpLoggingInterceptor logging =
        new HttpLoggingInterceptor(message -> logger.info(() -> Redaction.redactText(message)));
    String level = System.getenv(EnvNames.DASHSCOPE_NETWORK_LOGGING_LEVEL);
    HttpLoggingInterceptor.Level parsed = HttpLoggingInterceptor.Level.NONE;
    if (level != null) {
      try {
        parsed = HttpLoggingInterceptor.Level.valueOf(level.toUpperCase(Locale.ROOT));
      } catch (IllegalArgumentException ignored) {
        // unknown level falls back to NONE, matching the 2.x default
      }
    }
    logging.setLevel(parsed);
    logging.redactHeader("Authorization");
    logging.redactHeader("x-acs-security-token");
    logging.redactHeader("x-acs-accesskey-id");
    return logging;
  }

  /**
   * Execute one signed read op. {@code query} carries wire-name keys already serialized by {@link
   * ManagementOps#build}; the signer flattens/encodes them and the exact canonical query goes on
   * the wire. Failure policy: {@code raiseOnError} throws the crosswalked exception; otherwise the
   * failed envelope is returned (with a synthetic {@code HTTP_<status>} frame when the wire body
   * carried no code, so {@code isError()} still trips). Network failures always raise.
   */
  public ResponseEnvelope execute(
      String action, String method, String path, Map<String, ?> query, RequestOptions options) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    int retries = Math.max(opts.getMaxRetries() != null ? opts.getMaxRetries() : maxRetries, 0);
    String upperMethod = method.toUpperCase(Locale.ROOT);
    boolean retryable = "GET".equals(upperMethod) || "HEAD".equals(upperMethod);
    String clientRequestId =
        sdkHeadersDisabled() ? null : UUID.randomUUID().toString().replace("-", "");
    Map<String, String> sdkHeaders = sdkHeaders(clientRequestId);
    OkHttpClient callClient = clientFor(opts);

    for (int attempt = 0; attempt <= retries; attempt++) {
      ManagementCredential credential = credentials.resolve();
      SignedRequest signed =
          signer.sign(
              upperMethod,
              scheme,
              host,
              path,
              action,
              query,
              null,
              credential,
              USER_AGENT,
              sdkHeaders,
              opts.getHeaders());
      Request request = toOkHttp(signed);
      int status;
      Map<String, String> headers;
      String text;
      try {
        Response response = callClient.newCall(request).execute();
        try {
          status = response.code();
          headers = headersOf(response);
          text = readBodyText(response);
        } finally {
          response.close();
        }
      } catch (IOException e) {
        if (!retryable || attempt >= retries) {
          throw toTransportException(e, clientRequestId);
        }
        sleep(backoffDelay(attempt, null), clientRequestId);
        continue;
      }
      if (!retryable || !shouldRetry(status, headers) || attempt >= retries) {
        return handle(status, headers, text);
      }
      sleep(backoffDelay(attempt, headers), clientRequestId);
    }
    throw new IllegalStateException("unreachable retry loop exit");
  }

  private Request toOkHttp(SignedRequest signed) {
    // Feed the signer's encoded path/query verbatim: OkHttp must never re-encode the signed
    // query (a nextToken carrying =/+// would drift from the canonical string).
    HttpUrl url =
        HttpUrl.get(scheme + "://" + host)
            .newBuilder()
            .encodedPath(signed.getEncodedPath())
            .encodedQuery(signed.getCanonicalQuery().isEmpty() ? null : signed.getCanonicalQuery())
            .build();
    Request.Builder builder = new Request.Builder().url(url);
    for (Map.Entry<String, String> entry : signed.getHeaders().entrySet()) {
      builder.header(entry.getKey(), entry.getValue());
    }
    byte[] body = signed.getBody();
    if ("GET".equals(signed.getMethod())) {
      builder.get();
    } else if ("HEAD".equals(signed.getMethod())) {
      builder.head();
    } else {
      builder.method(
          signed.getMethod(),
          body == null ? RequestBody.create(new byte[0], null) : RequestBody.create(body, JSON));
    }
    return builder.build();
  }

  /** Per-call timeout override derives a client that shares the pool (OkHttp newBuilder). */
  private OkHttpClient clientFor(RequestOptions options) {
    Duration override = options.getTimeout();
    if (override != null) {
      return client.newBuilder().callTimeout(override).readTimeout(override).build();
    }
    return client;
  }

  private ResponseEnvelope handle(int status, Map<String, String> headers, String text) {
    boolean httpSuccess = status >= 200 && status < 300;
    JsonNode body;
    if (text.isEmpty()) {
      body = null;
    } else if (httpSuccess) {
      body = JsonSupport.readTree(text, headers);
    } else {
      // Gateway error pages may be HTML; never let a parse failure mask the HTTP error.
      body = JsonSupport.parseErrorBody(text);
    }
    ManagementErrors.Envelope envelope = ManagementErrors.readEnvelope(body, status);
    if (envelope.isSuccess()) {
      return new ResponseEnvelope(status, headers, body);
    }
    DashScopeException error = ManagementErrors.toException(envelope, headers);
    if (raiseOnError) {
      throw error;
    }
    // raiseOnError(false) callers judge failure via isError(), which keys off the envelope
    // "code"; backfill a synthetic frame when the wire body carried no code.
    JsonNode out = body;
    if (envelope.getCode() == null) {
      out = JsonSupport.errorFrame("HTTP_" + status, error.getMessage(), error.getRequestId());
    }
    return new ResponseEnvelope(status, headers, out);
  }

  private static Map<String, String> sdkHeaders(String clientRequestId) {
    if (sdkHeadersDisabled()) {
      return Collections.emptyMap();
    }
    Map<String, String> headers = new LinkedHashMap<>();
    headers.put("x-dashscope-sdk-client", "java-sdk/" + SdkInfo.VERSION + "/management2");
    headers.put("x-dashscope-sdk-session-id", SdkSession.ID);
    if (clientRequestId != null) {
      headers.put("x-dashscope-client-request-id", clientRequestId);
    }
    return headers;
  }

  /** 2.x-parity telemetry opt-out: DASHSCOPE_DISABLE_SDK_HEADERS=1/true. */
  private static boolean sdkHeadersDisabled() {
    String disable = System.getenv(EnvNames.DASHSCOPE_DISABLE_SDK_HEADERS);
    return "1".equals(disable) || "true".equalsIgnoreCase(disable);
  }

  private static boolean shouldRetry(int status, Map<String, String> headers) {
    String override = header(headers, "x-should-retry");
    if ("true".equalsIgnoreCase(override)) {
      return true;
    }
    if ("false".equalsIgnoreCase(override)) {
      return false;
    }
    return RETRYABLE_STATUS_CODES.contains(status);
  }

  private void sleep(long millis, String clientRequestId) {
    try {
      sleeper.sleep(millis);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new ApiConnectionException(
          SdkErrorCode.SDK_CONNECTION_INTERRUPTED.formatMessage(
              Collections.singletonMap("detail", "retry backoff")),
          SdkErrorCode.SDK_CONNECTION_INTERRUPTED.getCode(),
          clientRequestId,
          e);
    }
  }

  /** Backoff delay: server Retry-After wins (capped), else exponential + jitter. */
  static long backoffDelay(int attempt, Map<String, String> headers) {
    if (headers != null) {
      Long serverDelay = retryAfterMillis(headers);
      if (serverDelay != null) {
        return Math.min(serverDelay, MAX_BACKOFF_MS);
      }
    }
    long base = (long) Math.min(INITIAL_BACKOFF_MS * Math.pow(2, attempt), MAX_BACKOFF_MS);
    return base + (long) (base * JITTER_RATIO * ThreadLocalRandom.current().nextDouble());
  }

  /** Retry-After parsing: retry-after-ms, then numeric seconds, then HTTP-date. */
  private static Long retryAfterMillis(Map<String, String> headers) {
    String ms = header(headers, "retry-after-ms");
    if (ms != null) {
      try {
        return Math.max((long) Double.parseDouble(ms), 0L);
      } catch (NumberFormatException ignored) {
        // fall through to retry-after
      }
    }
    String value = header(headers, "retry-after");
    if (value == null) {
      return null;
    }
    try {
      return Math.max((long) (Double.parseDouble(value) * 1000.0), 0L);
    } catch (NumberFormatException ignored) {
      // fall through to HTTP-date
    }
    try {
      Instant target = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
      return Math.max(target.toEpochMilli() - System.currentTimeMillis(), 0L);
    } catch (RuntimeException ignored) {
      return null;
    }
  }

  private static String header(Map<String, String> headers, String name) {
    for (Map.Entry<String, String> entry : headers.entrySet()) {
      if (entry.getKey().equalsIgnoreCase(name)) {
        return entry.getValue();
      }
    }
    return null;
  }

  private static String readBodyText(Response response) throws IOException {
    ResponseBody body = response.body();
    return body == null ? "" : body.string();
  }

  private static Map<String, String> headersOf(Response response) {
    // Seed from the raw network exchange so OkHttp's transparent gzip does not strip
    // Content-Encoding/Content-Length from the public headers (HttpTransport parity).
    Map<String, String> out = new LinkedHashMap<>();
    Response network = response.networkResponse();
    if (network != null) {
      for (String name : network.headers().names()) {
        out.put(name, network.header(name));
      }
    }
    for (String name : response.headers().names()) {
      out.put(name, response.header(name));
    }
    return out;
  }

  private static RuntimeException toTransportException(IOException e, String clientRequestId) {
    String detail = "request: " + e.getMessage();
    if (e instanceof InterruptedIOException) {
      return new ApiTimeoutException(
          SdkErrorCode.SDK_TIMEOUT.formatMessage(Collections.singletonMap("detail", detail)),
          SdkErrorCode.SDK_TIMEOUT.getCode(),
          clientRequestId,
          e);
    }
    return new ApiConnectionException(
        SdkErrorCode.SDK_CONNECTION_ERROR.formatMessage(Collections.singletonMap("detail", detail)),
        SdkErrorCode.SDK_CONNECTION_ERROR.getCode(),
        clientRequestId,
        e);
  }

  @Override
  public void close() {
    if (ownsClient) {
      client.dispatcher().executorService().shutdown();
      client.connectionPool().evictAll();
    }
  }
}
