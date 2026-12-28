// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.transport;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.config.ResolvedConfig;
import com.alibaba.dashscope.errors.ApiStatusException;
import com.alibaba.dashscope.errors.DashScopeException;
import com.alibaba.dashscope.errors.Errors;
import com.alibaba.dashscope.errors.PublicErrorCode;
import com.alibaba.dashscope.errors.SdkErrorCode;
import com.alibaba.dashscope.transport.internal.SdkInterceptors;
import com.alibaba.dashscope.transport.sse.JobEventStream;
import com.alibaba.dashscope.transport.sse.SseStream;
import com.alibaba.dashscope.transport.ws.WsConnectionPool;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import okhttp3.ConnectionPool;
import okhttp3.Dispatcher;
import okhttp3.HttpUrl;
import okhttp3.Interceptor;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okhttp3.WebSocket;
import okio.BufferedSink;

/**
 * 3.0 HTTP transport (design §6): one OkHttpClient (pool maxRequests=100 / perHost=20, keepAlive
 * 5s, env-tunable), application-level retry/auth/UA interceptors, and the dual error layer —
 * non-2xx status and HTTP-200-with-business-code both map through {@link Errors}; with {@code
 * raiseOnError(false)} they instead surface on the returned envelope (2.x-style {@code isError()}
 * semantics). Network failures always raise.
 */
@Slf4j
public final class HttpTransport implements AutoCloseable {
  private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
  private static final Duration WRITE_TIMEOUT = Duration.ofSeconds(30);

  private final ResolvedConfig config;
  private final OkHttpClient client;
  private final boolean ownsClient;
  private final WsConnectionPool wsPool;
  private final boolean ownsWsPool;
  private final Object wsClientIdentity;
  private final StandaloneSockets standaloneSockets;

  public HttpTransport(ResolvedConfig config) {
    this(config, null, null);
  }

  private HttpTransport(
      ResolvedConfig config, WsConnectionPool rootPool, StandaloneSockets rootSockets) {
    this.config = config;
    this.wsPool = rootPool == null ? new WsConnectionPool(config) : rootPool;
    this.ownsWsPool = rootPool == null;
    this.standaloneSockets = rootSockets == null ? new StandaloneSockets() : rootSockets;
    OkHttpClient.Builder builder;
    if (config.getHttpClient() != null) {
      // A derived client shares its caller's pool and dispatcher; don't close either here.
      builder = config.getHttpClient().newBuilder();
      this.ownsClient = false;
    } else {
      Dispatcher dispatcher = new Dispatcher();
      dispatcher.setMaxRequests(config.getMaxRequests());
      dispatcher.setMaxRequestsPerHost(config.getMaxRequestsPerHost());
      builder =
          new OkHttpClient.Builder()
              .dispatcher(dispatcher)
              .connectionPool(
                  new ConnectionPool(
                      config.getMaxIdleConnections(),
                      config.getKeepAlive().toMillis(),
                      java.util.concurrent.TimeUnit.MILLISECONDS))
              .connectTimeout(CONNECT_TIMEOUT)
              .writeTimeout(WRITE_TIMEOUT)
              .retryOnConnectionFailure(true);
      this.ownsClient = true;
    }
    // Never auto-follow redirects (owned or injected client): a cross-origin 302 from a custom
    // baseUrl/gateway would forward X-DashScope-WorkSpace and caller custom headers to the
    // Location target (OkHttp only strips Authorization). 3xx surfaces as an error instead,
    // matching the management plane.
    builder
        .followRedirects(false)
        .followSslRedirects(false)
        .readTimeout(config.getTimeout())
        .callTimeout(config.getTimeout());
    this.client = SdkInterceptors.install(builder, config.getNetworkLoggingLevel()).build();
    this.wsClientIdentity = config.getHttpClient() == null ? client : config.getHttpClient();
  }

  /** Sharing constructor for withOptions()-derived clients: same underlying pool. */
  private HttpTransport(
      ResolvedConfig config,
      OkHttpClient shared,
      WsConnectionPool rootPool,
      Object identity,
      StandaloneSockets rootSockets) {
    this.config = config;
    this.wsPool = rootPool;
    this.ownsWsPool = false;
    this.wsClientIdentity = identity;
    this.standaloneSockets = rootSockets;
    this.client =
        shared
            .newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .readTimeout(config.getTimeout())
            .callTimeout(config.getTimeout())
            .build();
    this.ownsClient = false;
  }

  /**
   * Derive a transport reusing this one's connection pool (design §2 withOptions) — unless the
   * override injects a different {@link okhttp3.OkHttpClient}, which is honored by deriving from it
   * (sharing its pool, with interceptors ensured by the constructor).
   */
  public HttpTransport derive(ResolvedConfig newConfig) {
    OkHttpClient injected = newConfig.getHttpClient();
    if (injected != null && injected != wsClientIdentity) {
      return new HttpTransport(newConfig, wsPool, standaloneSockets);
    }
    // Always share: a derived transport never owns the client, and the owner's close() governs
    // the pool — derived transports must not outlive their owner either way.
    return new HttpTransport(newConfig, client, wsPool, wsClientIdentity, standaloneSockets);
  }

  HttpTransport derive(OkHttpClient shared) {
    return new HttpTransport(config, shared, wsPool, wsClientIdentity, standaloneSockets);
  }

  public ResolvedConfig config() {
    return config;
  }

  /** The shared OkHttpClient (same pool + auth/UA/retry interceptors); used by the ws transport. */
  public OkHttpClient okhttp() {
    return client;
  }

  /** SDK-internal sequential task-protocol pool, owned by the root transport. */
  public WsConnectionPool wsConnectionPool() {
    return wsPool;
  }

  /**
   * Stable identity across timeout-only derivations; replacement HTTP clients partition sockets.
   */
  public Object wsClientIdentity() {
    return wsClientIdentity;
  }

  /** SDK-internal ownership for non-pooled model sessions; register after publishing the socket. */
  public void registerWebSocket(WebSocket socket, Runnable close) {
    standaloneSockets.register(socket, close);
  }

  /** Remove ownership only after actual physical termination. */
  public void unregisterWebSocket(WebSocket socket) {
    standaloneSockets.remove(socket);
  }

  private static final class StandaloneSockets {
    private final Map<WebSocket, Runnable> sockets = new LinkedHashMap<>();
    private boolean closed;

    void register(WebSocket socket, Runnable close) {
      synchronized (this) {
        if (!closed) {
          sockets.put(socket, close);
          return;
        }
      }
      close.run();
      throw Errors.fromSdkErrorCode(
          SdkErrorCode.SDK_WS_ILLEGAL_STATE,
          Collections.singletonMap("detail", "root client is closed"));
    }

    synchronized void remove(WebSocket socket) {
      sockets.remove(socket);
    }

    void close() {
      java.util.List<Runnable> closers;
      synchronized (this) {
        if (closed) return;
        closed = true;
        closers = new java.util.ArrayList<>(sockets.values());
        sockets.clear();
      }
      for (Runnable close : closers) close.run();
    }
  }

  /** POST {@code path} (relative to the resolved base URL) with a JSON body. */
  public ResponseEnvelope execute(
      String path, JsonNode body, String module, RequestOptions options) {
    Request request = buildRequest(path, body, module, options, false, "POST");
    Response response = send(request, options, false);
    return handleResponse(response);
  }

  /** PUT {@code path} with a JSON body (deployments scale). */
  public ResponseEnvelope executePut(
      String path, JsonNode body, String module, RequestOptions options) {
    Request request = buildRequest(path, body, module, options, false, "PUT");
    Response response = send(request, options, false);
    return handleResponse(response);
  }

  /**
   * POST whose success body is not pre-checked for a business error frame (HappyOyster numeric
   * {code,message,data} envelope: code 0 is success and the resource owns the unwrap).
   */
  public ResponseEnvelope executeUnchecked(
      String path, JsonNode body, String module, RequestOptions options) {
    Request request = buildRequest(path, body, module, options, false, "POST");
    Response response = send(request, options, false);
    return handleResponse(response, false);
  }

  /** POST with extra request headers (e.g. {@code X-DashScope-Async: enable} for job submit). */
  public ResponseEnvelope execute(
      String path,
      JsonNode body,
      Map<String, String> extraHeaders,
      String module,
      RequestOptions options) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    RequestOptions.Builder merged =
        RequestOptions.builder()
            .timeout(opts.getTimeout())
            .maxRetries(opts.getMaxRetries())
            .apiKey(opts.getApiKey())
            .workspace(opts.getWorkspace())
            .enableEncryption(opts.getEnableEncryption())
            .headers(opts.getHeaders())
            .headers(extraHeaders);
    RequestOptions mergedOptions = merged.build();
    Request request = buildRequest(path, body, module, mergedOptions, false, "POST");
    Response response = send(request, mergedOptions, false);
    return handleResponse(response);
  }

  /** GET {@code path} with query parameters (jobs fetch/cancel/list). */
  public ResponseEnvelope executeGet(
      String path, Map<String, String> query, String module, RequestOptions options) {
    return executeGetWithQueryParams(path, QueryParams.of(query), module, options);
  }

  /**
   * GET {@code path} with ordered multi-value query parameters (repeated keys keep their order).
   */
  public ResponseEnvelope executeGetWithQueryParams(
      String path, QueryParams query, String module, RequestOptions options) {
    Request request =
        bodyless(
            "GET", resolveUrl(path), query, module, options, "application/json; charset=utf-8");
    return handleResponse(send(request, options, false));
  }

  /** GET variant of {@link #executeUnchecked}: no business-error pre-check on the success body. */
  public ResponseEnvelope executeGetUnchecked(
      String path, Map<String, String> query, String module, RequestOptions options) {
    Request request =
        bodyless(
            "GET",
            resolveUrl(path),
            query == null ? null : QueryParams.of(query),
            module,
            options,
            "application/json; charset=utf-8");
    return handleResponse(send(request, options, false), false);
  }

  /** DELETE an SDK resource. */
  public ResponseEnvelope executeDelete(String path, String module, RequestOptions options) {
    Request request =
        bodyless(
            "DELETE", resolveUrl(path), null, module, options, "application/json; charset=utf-8");
    return handleResponse(send(request, options, false));
  }

  Request bodyless(
      String method,
      String url,
      QueryParams query,
      String module,
      RequestOptions options,
      String accept) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    String apiKey = opts.getApiKey() != null ? opts.getApiKey() : config.getApiKey();
    if (apiKey == null || apiKey.isEmpty()) {
      throw Errors.fromSdkErrorCode(SdkErrorCode.SDK_INVALID_API_KEY);
    }
    String workspace = opts.getWorkspace() != null ? opts.getWorkspace() : config.getWorkspace();
    HttpUrl.Builder urlBuilder = HttpUrl.get(url).newBuilder();
    if (query != null) {
      for (Map.Entry<String, String> e : query.entries()) {
        urlBuilder.addQueryParameter(e.getKey(), e.getValue());
      }
    }
    Request.Builder builder =
        new Request.Builder()
            .url(urlBuilder.build())
            .method(method, null)
            .tag(RequestTags.Auth.class, new RequestTags.Auth(apiKey, workspace))
            .tag(
                RequestTags.MaxRetries.class,
                new RequestTags.MaxRetries(
                    opts.getMaxRetries() != null ? opts.getMaxRetries() : config.getMaxRetries()));
    if ("DELETE".equals(method)) builder.delete();
    if (accept != null) builder.header("Accept", accept);
    if (module != null && !module.isEmpty()) {
      builder.tag(RequestTags.Module.class, new RequestTags.Module(module));
    }
    for (Map.Entry<String, String> e : opts.getHeaders().entrySet()) {
      builder.header(e.getKey(), e.getValue());
    }
    return builder.build();
  }

  /**
   * Multipart POST (files upload): form fields first, the file part last; rides the same
   * auth/retry/UA pipeline as JSON posts. Bytes, not a live handle: transport retries must be able
   * to re-send the full body.
   */
  public ResponseEnvelope executeForm(
      String path,
      Map<String, String> fields,
      String fileField,
      String fileName,
      byte[] content,
      String contentType,
      String module,
      RequestOptions options) {
    Request request =
        formRequest(
            resolveUrl(path),
            fields,
            fileField,
            fileName,
            RequestBody.create(content, MediaType.get(contentType)),
            module,
            options);
    return handleResponse(send(request, options, false));
  }

  Request formRequest(
      String url,
      Map<String, String> fields,
      String fileField,
      String fileName,
      RequestBody content,
      String module,
      RequestOptions options) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    String apiKey = opts.getApiKey() != null ? opts.getApiKey() : config.getApiKey();
    if (apiKey == null || apiKey.isEmpty()) {
      throw Errors.fromSdkErrorCode(SdkErrorCode.SDK_INVALID_API_KEY);
    }
    String workspace = opts.getWorkspace() != null ? opts.getWorkspace() : config.getWorkspace();
    MultipartBody.Builder body = new MultipartBody.Builder().setType(MultipartBody.FORM);
    if (fields != null) {
      fields.forEach(body::addFormDataPart);
    }
    body.addFormDataPart(fileField, fileName, content);
    Request.Builder builder =
        new Request.Builder()
            .url(url)
            .post(body.build())
            .tag(RequestTags.Auth.class, new RequestTags.Auth(apiKey, workspace))
            .tag(
                RequestTags.MaxRetries.class,
                new RequestTags.MaxRetries(
                    opts.getMaxRetries() != null ? opts.getMaxRetries() : config.getMaxRetries()))
            .header("Accept", "application/json; charset=utf-8");
    if (module != null && !module.isEmpty()) {
      builder.tag(RequestTags.Module.class, new RequestTags.Module(module));
    }
    for (Map.Entry<String, String> e : opts.getHeaders().entrySet()) {
      builder.header(e.getKey(), e.getValue());
    }
    return builder.build();
  }

  /**
   * GET returning raw bytes without JSON parsing of success bodies (batch file downloads). Only 2xx
   * is a success: redirects are deliberately disabled, so a 3xx must surface as an error instead of
   * being mistaken for the file body. Errors go through the standard error envelope and raise when
   * configured.
   */
  public RawResponse executeGetRaw(String path, String module, RequestOptions options) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    String apiKey = opts.getApiKey() != null ? opts.getApiKey() : config.getApiKey();
    if (apiKey == null || apiKey.isEmpty()) {
      throw Errors.fromSdkErrorCode(SdkErrorCode.SDK_INVALID_API_KEY);
    }
    String workspace = opts.getWorkspace() != null ? opts.getWorkspace() : config.getWorkspace();
    Request.Builder builder =
        new Request.Builder()
            .url(resolveUrl(path))
            .get()
            .tag(RequestTags.Auth.class, new RequestTags.Auth(apiKey, workspace))
            .tag(
                RequestTags.MaxRetries.class,
                new RequestTags.MaxRetries(
                    opts.getMaxRetries() != null ? opts.getMaxRetries() : config.getMaxRetries()));
    if (module != null && !module.isEmpty()) {
      builder.tag(RequestTags.Module.class, new RequestTags.Module(module));
    }
    for (Map.Entry<String, String> e : opts.getHeaders().entrySet()) {
      builder.header(e.getKey(), e.getValue());
    }
    Response response = send(builder.build(), opts, false);
    Map<String, String> headers = headersOf(response);
    int status = response.code();
    byte[] bytes;
    try {
      bytes = response.body() == null ? new byte[0] : response.body().bytes();
    } catch (IOException e) {
      throw toException(e);
    } finally {
      response.close();
    }
    String requestId = JsonSupport.requestId(null, headers);
    if (status < 200 || status >= 300) {
      JsonNode errorBody =
          JsonSupport.parseErrorBody(new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
      String code = JsonSupport.errorCode(errorBody);
      if (code == null) {
        code = "HTTP_" + status;
      }
      ApiStatusException error =
          Errors.fromStatus(
              status,
              code,
              messageOr(errorBody, "HTTP " + status),
              JsonSupport.requestId(errorBody, headers),
              JsonSupport.toPlainValue(errorBody),
              headers);
      if (config.isRaiseOnError()) {
        throw error;
      }
      return new RawResponse(
          status, headers, bytes, code, error.getMessage(), error.getRequestId());
    }
    return new RawResponse(status, headers, bytes, null, null, requestId);
  }

  /**
   * POST with SSE: returns the open stream. The initial HTTP layer always raises on failure (there
   * is no response object to hand back); in-stream error frames follow raiseOnError.
   */
  public SseStream executeStream(
      String path, JsonNode body, String module, RequestOptions options) {
    return executeStream(path, body, module, null, options);
  }

  /** SSE variant carrying a User-Agent suffix (multimodal incremental_to_full parity). */
  public SseStream executeStream(
      String path, JsonNode body, String module, String userAgentSuffix, RequestOptions options) {
    AudioResponse response = executeAudioStream(path, body, module, userAgentSuffix, options);
    if (!response.isJson()) {
      return response.stream();
    }
    JsonNode jsonBody = response.body();
    Map<String, String> headers = response.headers();
    if (JsonSupport.isErrorFrame(jsonBody)) {
      throw Errors.fromBusinessCode(
          JsonSupport.errorCode(jsonBody),
          JsonSupport.errorMessage(jsonBody),
          JsonSupport.requestId(jsonBody, headers),
          JsonSupport.toPlainValue(jsonBody),
          headers);
    }
    throw Errors.fromCatalogEntry(
        PublicErrorCode.INTERNAL_ERROR,
        "expected an audio SSE response but received application/json",
        JsonSupport.requestId(jsonBody, headers),
        JsonSupport.toPlainValue(jsonBody),
        headers,
        null);
  }

  /**
   * SSE request for the {@code audio} module, which may legitimately answer with a single JSON body
   * (TTS audio-URL form) instead of frames. Other modules always come back as a stream. Shares the
   * auth/retry pipeline with {@link #executeStream}.
   */
  public AudioResponse executeAudioStream(
      String path, JsonNode body, String module, RequestOptions options) {
    return executeAudioStream(path, body, module, null, options);
  }

  /** Audio variant carrying a User-Agent suffix. */
  public AudioResponse executeAudioStream(
      String path, JsonNode body, String module, String userAgentSuffix, RequestOptions options) {
    Request request = buildRequest(path, body, module, options, true, "POST");
    if (userAgentSuffix != null && !userAgentSuffix.isEmpty()) {
      request =
          request
              .newBuilder()
              .tag(
                  RequestTags.UserAgentSuffix.class,
                  new RequestTags.UserAgentSuffix(userAgentSuffix))
              .build();
    }
    Response response = send(request, options, true);
    if (!response.isSuccessful()) {
      String text = readBodyText(response);
      response.close();
      JsonNode errorBody = JsonSupport.parseErrorBody(text);
      throw Errors.fromStatus(
          response.code(),
          JsonSupport.errorCode(errorBody),
          messageOr(errorBody, text),
          JsonSupport.requestId(errorBody, headersOf(response)),
          JsonSupport.toPlainValue(errorBody),
          headersOf(response));
    }
    Map<String, String> headers = headersOf(response);
    if ("audio".equals(module)) {
      ResponseBody responseBody = response.body();
      MediaType contentType = responseBody == null ? null : responseBody.contentType();
      if (contentType != null
          && "application".equals(contentType.type())
          && "json".equals(contentType.subtype())) {
        try {
          String text = readBodyText(response);
          JsonNode jsonBody = text.isEmpty() ? null : JsonSupport.readTree(text, headers);
          return new AudioResponse(headers, decryptBody(jsonBody, response, headers));
        } finally {
          response.close();
        }
      }
    }
    RequestTags.Encryption encryption = request.tag(RequestTags.Encryption.class);
    return new AudioResponse(
        headers, new SseStream(response, encryption == null ? null : encryption.config));
  }

  /**
   * Outcome of {@link #executeAudioStream}: either an open SSE stream or the complete JSON body
   * (TTS models answering with an audio URL). An already-closed response backs the JSON form.
   */
  public static final class AudioResponse {
    private final Map<String, String> headers;
    private final JsonNode body;
    private final SseStream stream;

    private AudioResponse(Map<String, String> headers, JsonNode body) {
      this.headers = Collections.unmodifiableMap(new LinkedHashMap<>(headers));
      this.body = body;
      this.stream = null;
    }

    private AudioResponse(Map<String, String> headers, SseStream stream) {
      this.headers = Collections.unmodifiableMap(new LinkedHashMap<>(headers));
      this.body = null;
      this.stream = stream;
    }

    public boolean isJson() {
      return stream == null;
    }

    public JsonNode body() {
      return body;
    }

    public SseStream stream() {
      return stream;
    }

    public Map<String, String> headers() {
      return headers;
    }
  }

  /**
   * GET a job-event SSE endpoint (fine-tunes/deployments): the {@code event:error}/{@code status:}
   * framing, not the plain {@code data:}-only shape of {@link #executeStream}. The initial HTTP
   * layer always raises on failure.
   */
  public JobEventStream executeJobEventStream(String path, String module, RequestOptions options) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    String apiKey = opts.getApiKey() != null ? opts.getApiKey() : config.getApiKey();
    if (apiKey == null || apiKey.isEmpty()) {
      throw Errors.fromSdkErrorCode(SdkErrorCode.SDK_INVALID_API_KEY);
    }
    String workspace = opts.getWorkspace() != null ? opts.getWorkspace() : config.getWorkspace();
    Request.Builder builder =
        new Request.Builder()
            .url(config.getBaseUrl() + path)
            .get()
            .tag(RequestTags.Auth.class, new RequestTags.Auth(apiKey, workspace))
            .tag(
                RequestTags.MaxRetries.class,
                new RequestTags.MaxRetries(
                    opts.getMaxRetries() != null ? opts.getMaxRetries() : config.getMaxRetries()))
            .tag(RequestTags.NoRetry.class, RequestTags.NoRetry.INSTANCE)
            .header("Accept", "text/event-stream")
            .header("Cache-Control", "no-cache")
            .header("X-Accel-Buffering", "no");
    if (module != null && !module.isEmpty()) {
      builder.tag(RequestTags.Module.class, new RequestTags.Module(module));
    }
    for (Map.Entry<String, String> e : opts.getHeaders().entrySet()) {
      builder.header(e.getKey(), e.getValue());
    }
    Response response = send(builder.build(), opts, true);
    if (!response.isSuccessful()) {
      String text = readBodyText(response);
      response.close();
      JsonNode errorBody = JsonSupport.parseErrorBody(text);
      throw Errors.fromStatus(
          response.code(),
          JsonSupport.errorCode(errorBody),
          messageOr(errorBody, text),
          JsonSupport.requestId(errorBody, headersOf(response)),
          JsonSupport.toPlainValue(errorBody),
          headersOf(response));
    }
    return new JobEventStream(response);
  }

  /**
   * GET an SSE endpoint with the plain {@code data:}-frame shape (agentstudio session streams).
   * Repeated query keys (e.g. {@code event_deltas[]=message}) are pre-encoded into {@code path};
   * single-valued params may use {@code query}. Raises on open failure.
   */
  public SseStream executeGetStream(
      String path, Map<String, String> query, String module, RequestOptions options) {
    return openGetStream(resolveUrl(path), query, module, options);
  }

  SseStream openGetStream(
      String url, Map<String, String> query, String module, RequestOptions options) {
    Request request =
        bodyless("GET", url, QueryParams.of(query), module, options, "text/event-stream");
    Request.Builder builder =
        request.newBuilder().tag(RequestTags.NoRetry.class, RequestTags.NoRetry.INSTANCE);
    if (request.header("Cache-Control") == null) builder.header("Cache-Control", "no-cache");
    if (request.header("X-Accel-Buffering") == null) builder.header("X-Accel-Buffering", "no");
    Response response = send(builder.build(), options, true);
    if (!response.isSuccessful()) {
      String text = readBodyText(response);
      response.close();
      JsonNode errorBody = JsonSupport.parseErrorBody(text);
      throw Errors.fromStatus(
          response.code(),
          JsonSupport.errorCode(errorBody),
          messageOr(errorBody, text),
          JsonSupport.requestId(errorBody, headersOf(response)),
          JsonSupport.toPlainValue(errorBody),
          headersOf(response));
    }
    MediaType type = response.body() == null ? null : response.body().contentType();
    if (type == null
        || !"text".equalsIgnoreCase(type.type())
        || !"event-stream".equalsIgnoreCase(type.subtype())) {
      response.close();
      throw Errors.fromSdkErrorCode(
          SdkErrorCode.SDK_AGENTSTUDIO_STREAM_ERROR.getCode(),
          "Expected text/event-stream; received " + type,
          null);
    }
    return new SseStream(response);
  }

  /**
   * GET returning the raw response body bytes (file downloads). No whole-call timeout — the read
   * timeout bounds the gap between packets, so large bodies are not cut off. No {@code Accept}
   * header is set. Raises on open failure.
   */
  public byte[] executeGetBytes(String path, String module, RequestOptions options) {
    Request request =
        bodyless("GET", resolveUrl(path), null, module, options, null)
            .newBuilder()
            .tag(RequestTags.NoRetry.class, RequestTags.NoRetry.INSTANCE)
            .build();
    return readBytes(send(request, options, true));
  }

  static byte[] readBytes(Response response) {
    if (!response.isSuccessful()) {
      String text = readBodyText(response);
      response.close();
      JsonNode errorBody = JsonSupport.parseErrorBody(text);
      throw Errors.fromStatus(
          response.code(),
          JsonSupport.errorCode(errorBody),
          messageOr(errorBody, text),
          JsonSupport.requestId(errorBody, headersOf(response)),
          JsonSupport.toPlainValue(errorBody),
          headersOf(response));
    }
    try (ResponseBody body = response.body()) {
      return body == null ? new byte[0] : body.bytes();
    } catch (IOException e) {
      throw toException(e);
    }
  }

  Request buildRequest(
      String path,
      JsonNode body,
      String module,
      RequestOptions options,
      boolean stream,
      String httpMethod) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    String apiKey = opts.getApiKey() != null ? opts.getApiKey() : config.getApiKey();
    if (apiKey == null || apiKey.isEmpty()) {
      throw Errors.fromSdkErrorCode(SdkErrorCode.SDK_INVALID_API_KEY);
    }
    String workspace = opts.getWorkspace() != null ? opts.getWorkspace() : config.getWorkspace();
    EncryptionConfig encryptionConfig;
    JsonNode wireBody;
    try {
      encryptionConfig = encryptionConfig(body, opts);
      wireBody =
          encryptionConfig == null ? body : EncryptionUtils.encryptInput(body, encryptionConfig);
    } catch (DashScopeException e) {
      throw e;
    } catch (RuntimeException e) {
      throw Errors.fromCatalogEntry(
          PublicErrorCode.INTERNAL_ERROR,
          "failed to prepare encrypted request: " + e.getMessage(),
          null,
          JsonSupport.toPlainValue(body),
          null,
          e);
    }

    Request.Builder builder =
        new Request.Builder()
            // Absolute URLs bypass the resolved base URL (decision's compatible-mode root).
            .url(isAbsolute(path) ? path : config.getBaseUrl() + path)
            .tag(RequestTags.Auth.class, new RequestTags.Auth(apiKey, workspace))
            .tag(
                RequestTags.MaxRetries.class,
                new RequestTags.MaxRetries(
                    opts.getMaxRetries() != null ? opts.getMaxRetries() : config.getMaxRetries()))
            .header("Content-Type", "application/json");
    if (encryptionConfig != null) {
      builder
          .tag(RequestTags.Encryption.class, new RequestTags.Encryption(encryptionConfig))
          .header("X-DashScope-EncryptionKey", encryptionConfig.keyHeader());
    }
    if (module != null && !module.isEmpty()) {
      builder.tag(RequestTags.Module.class, new RequestTags.Module(module));
    }
    if (stream) {
      builder
          .tag(RequestTags.NoRetry.class, RequestTags.NoRetry.INSTANCE)
          .header("Accept", "text/event-stream")
          .header("Cache-Control", "no-cache")
          .header("X-Accel-Buffering", "no")
          .header("X-DashScope-SSE", "enable");
    } else {
      builder.header("Accept", "application/json; charset=utf-8");
    }
    if (wireBody != null) {
      builder.method(httpMethod, RequestBody.create(wireBody.toString(), JSON));
    } else {
      builder.method(httpMethod, RequestBody.create(new byte[0], null));
    }
    for (Map.Entry<String, String> e : opts.getHeaders().entrySet()) {
      builder.header(e.getKey(), e.getValue());
    }
    return builder.build();
  }

  private static boolean isAbsolute(String path) {
    return path.startsWith("http://") || path.startsWith("https://");
  }

  /** Absolute URLs bypass the resolved base URL (compatible-mode roots); relative paths append. */
  private String resolveUrl(String path) {
    return isAbsolute(path) ? path : config.getBaseUrl() + path;
  }

  private EncryptionConfig encryptionConfig(JsonNode body, RequestOptions options) {
    if (!Boolean.TRUE.equals(options.getEnableEncryption())
        || body == null
        || !body.isObject()
        || !body.has("input")
        || !body.get("input").isObject()) {
      return null;
    }
    RequestOptions keyOptions = options.toBuilder().enableEncryption(false).build();
    return new EncryptionKeys(this).createConfig(keyOptions);
  }

  private Response send(Request request, RequestOptions options, boolean stream) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    int maxRetries = opts.getMaxRetries() != null ? opts.getMaxRetries() : config.getMaxRetries();
    boolean noRetry = maxRetries == 0 || request.tag(RequestTags.NoRetry.class) != null;
    OkHttpClient callClient = clientFor(opts, stream, noRetry);
    long startNanos = System.nanoTime();
    log.debug("HTTP request: {} {}", request.method(), request.url());
    try {
      Response response = callClient.newCall(request).execute();
      log.debug(
          "HTTP response: {} {} in {}ms, requestId={}",
          response.code(),
          request.url(),
          (System.nanoTime() - startNanos) / 1_000_000,
          JsonSupport.findRequestId(response.headers().toMultimap()));
      return response;
    } catch (IOException e) {
      log.debug("HTTP request failed: {} {}: {}", request.method(), request.url(), e.getMessage());
      throw toException(e);
    }
  }

  private static Response forbidBodyReplay(Interceptor.Chain chain) throws IOException {
    Request request = chain.request();
    RequestBody body = request.body();
    if (body != null && !body.isOneShot()) {
      // Connection retry settings alone do not prevent HTTP follow-ups such as 503 with
      // Retry-After: 0 from re-sending the same body.
      request = request.newBuilder().method(request.method(), oneShotBody(body)).build();
    }
    return chain.proceed(request);
  }

  private static RequestBody oneShotBody(RequestBody body) {
    return new RequestBody() {
      @Override
      public MediaType contentType() {
        return body.contentType();
      }

      @Override
      public long contentLength() throws IOException {
        return body.contentLength();
      }

      @Override
      public void writeTo(BufferedSink sink) throws IOException {
        body.writeTo(sink);
      }

      @Override
      public boolean isDuplex() {
        return body.isDuplex();
      }

      @Override
      public boolean isOneShot() {
        return true;
      }
    };
  }

  /** Per-call timeout and retry overrides derive a client that shares the pool. */
  private OkHttpClient clientFor(RequestOptions options, boolean stream, boolean noRetry) {
    Duration override = options.getTimeout();
    if (!stream && override == null && !noRetry) {
      return client;
    }
    OkHttpClient.Builder builder = client.newBuilder();
    if (noRetry) {
      // Mark it only after the SDK logger has seen the original, loggable request body.
      builder.retryOnConnectionFailure(false).addInterceptor(HttpTransport::forbidBodyReplay);
    }
    if (stream) {
      // Streams must not carry a whole-call timeout; readTimeout bounds the gap between frames.
      builder.callTimeout(Duration.ZERO);
      if (override != null) {
        builder.readTimeout(override);
      }
    } else if (override != null) {
      builder.callTimeout(override).readTimeout(override);
    }
    return builder.build();
  }

  private ResponseEnvelope handleResponse(Response response) {
    return handleResponse(response, true);
  }

  ResponseEnvelope handleResponse(Response response, boolean checkBusinessCode) {
    String text = readBodyText(response);
    Map<String, String> headers = headersOf(response);
    boolean raiseOnError = config.isRaiseOnError();

    if (!response.isSuccessful()) {
      JsonNode errorBody = decryptBody(JsonSupport.parseErrorBody(text), response, headers);
      // Code-less gateway bodies (plain text / HTML) still carry the HTTP_<status> convention so
      // the error family always has a code, matching the raw-exchange paths.
      String wireCode = JsonSupport.errorCode(errorBody);
      if (wireCode == null) {
        wireCode = "HTTP_" + response.code();
      }
      ApiStatusException error =
          Errors.fromStatus(
              response.code(),
              wireCode,
              messageOr(errorBody, text),
              JsonSupport.requestId(errorBody, headers),
              JsonSupport.toPlainValue(errorBody),
              headers);
      response.close();
      if (raiseOnError) {
        throw error;
      }
      // raiseOnError(false) callers judge failure via isError(), which keys off the envelope
      // "code". Unparseable (gateway HTML error pages) or code-less bodies must still surface
      // as errors, so backfill a synthetic frame when the wire body carried no code.
      JsonNode body = errorBody;
      if (JsonSupport.errorCode(body) == null) {
        body =
            JsonSupport.errorFrame(
                "HTTP_" + response.code(), error.getMessage(), error.getRequestId());
      }
      return new ResponseEnvelope(response.code(), headers, body);
    }

    JsonNode body = text.isEmpty() ? null : JsonSupport.readTree(text, headers);
    body = decryptBody(body, response, headers);
    if (checkBusinessCode && JsonSupport.isErrorFrame(body)) {
      ApiStatusException error =
          Errors.fromBusinessCode(
              JsonSupport.errorCode(body),
              JsonSupport.errorMessage(body),
              JsonSupport.requestId(body, headers),
              JsonSupport.toPlainValue(body),
              headers);
      if (raiseOnError) {
        throw error;
      }
    }
    return new ResponseEnvelope(response.code(), headers, body);
  }

  private static JsonNode decryptBody(
      JsonNode body, Response response, Map<String, String> headers) {
    RequestTags.Encryption encryption = response.request().tag(RequestTags.Encryption.class);
    if (encryption == null || body == null) {
      return body;
    }
    try {
      return EncryptionUtils.decryptOutput(body, encryption.config);
    } catch (RuntimeException e) {
      throw Errors.fromCatalogEntry(
          PublicErrorCode.INTERNAL_ERROR,
          "failed to decrypt response output: " + e.getMessage(),
          JsonSupport.requestId(body, headers),
          JsonSupport.toPlainValue(body),
          headers,
          e);
    }
  }

  private static String readBodyText(Response response) {
    ResponseBody body = response.body();
    if (body == null) {
      return "";
    }
    try {
      return body.string();
    } catch (IOException e) {
      throw toException(e);
    }
  }

  private static Map<String, String> headersOf(Response response) {
    // OkHttp's transparent gzip decompression strips Content-Encoding/Content-Length from the
    // application-layer headers; seed from the raw network exchange so the public headers keep
    // what the API actually sent, then overlay any application-layer edits on top.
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

  private static String messageOr(JsonNode body, String fallback) {
    String message = JsonSupport.errorMessage(body);
    return message != null ? message : fallback;
  }

  static RuntimeException toException(IOException e) {
    if (e instanceof InterruptedIOException) {
      return Errors.timeout(SdkErrorCode.SDK_TIMEOUT, "request: " + e.getMessage(), e);
    }
    return Errors.connection(SdkErrorCode.SDK_CONNECTION_ERROR, "request: " + e.getMessage(), e);
  }

  @Override
  public void close() {
    if (ownsWsPool) {
      standaloneSockets.close();
      wsPool.close();
    }
    if (ownsClient) {
      client.dispatcher().executorService().shutdown();
      client.connectionPool().evictAll();
    }
  }
}
