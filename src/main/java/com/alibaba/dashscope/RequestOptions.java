// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import com.alibaba.dashscope.transport.ws.WsConnectionInfo;
import com.alibaba.dashscope.transport.ws.WsSessionInfo;
import com.alibaba.dashscope.transport.ws.WsTaskInfo;
import com.alibaba.dashscope.types.audio.LastResponse;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Per-call overrides (design §2): every resource method has a {@code (params, RequestOptions)}
 * overload. Null overrides inherit client config; null lifecycle callbacks disable notification.
 */
public final class RequestOptions {
  public static final RequestOptions NONE = builder().build();

  private final Duration timeout;
  private final Integer maxRetries;
  private final String apiKey;
  private final String workspace;
  private final Map<String, String> headers;
  private final Boolean enableEncryption;
  private final Integer wsQueueCapacity;
  private final Consumer<WsConnectionInfo> onConnected;
  private final Consumer<WsTaskInfo> onTaskStarted;
  private final Consumer<WsSessionInfo> onSessionCreated;
  private final Consumer<LastResponse> onTaskFinished;

  private RequestOptions(Builder b) {
    this.timeout = b.timeout;
    this.maxRetries = b.maxRetries;
    this.apiKey = b.apiKey;
    this.workspace = b.workspace;
    this.headers =
        b.headers == null
            ? Collections.emptyMap()
            : Collections.unmodifiableMap(new LinkedHashMap<>(b.headers));
    this.enableEncryption = b.enableEncryption;
    this.wsQueueCapacity = b.wsQueueCapacity;
    this.onConnected = b.onConnected;
    this.onTaskStarted = b.onTaskStarted;
    this.onSessionCreated = b.onSessionCreated;
    this.onTaskFinished = b.onTaskFinished;
  }

  public static Builder builder() {
    return new Builder();
  }

  public Builder toBuilder() {
    return new Builder()
        .timeout(timeout)
        .maxRetries(maxRetries)
        .apiKey(apiKey)
        .workspace(workspace)
        .headers(headers)
        .enableEncryption(enableEncryption)
        .wsQueueCapacity(wsQueueCapacity)
        .onConnected(onConnected)
        .onTaskStarted(onTaskStarted)
        .onSessionCreated(onSessionCreated)
        .onTaskFinished(onTaskFinished);
  }

  /** Single-request timeout; overrides the client default for this call only. */
  public Duration getTimeout() {
    return timeout;
  }

  public Integer getMaxRetries() {
    return maxRetries;
  }

  public String getApiKey() {
    return apiKey;
  }

  public String getWorkspace() {
    return workspace;
  }

  /** Extra headers; applied last, may override SDK-set headers. */
  public Map<String, String> getHeaders() {
    return headers;
  }

  /** Enables the DashScope encrypted HTTP channel for this call. */
  public Boolean getEnableEncryption() {
    return enableEncryption;
  }

  /** Per-task buffer limit; null inherits the shared connection limit, and 0 is unbounded. */
  public Integer getWsQueueCapacity() {
    return wsQueueCapacity;
  }

  /** Callbacks run serially per connection on the common pool and may arrive after close(). */
  public Consumer<WsConnectionInfo> getOnConnected() {
    return onConnected;
  }

  public Consumer<WsTaskInfo> getOnTaskStarted() {
    return onTaskStarted;
  }

  public Consumer<WsSessionInfo> getOnSessionCreated() {
    return onSessionCreated;
  }

  /** ASR/TTS only: fired once on task-finished with the latest non-empty usage, not a sum. */
  public Consumer<LastResponse> getOnTaskFinished() {
    return onTaskFinished;
  }

  public static final class Builder {
    private Duration timeout;
    private Integer maxRetries;
    private String apiKey;
    private String workspace;
    private Map<String, String> headers;
    private Boolean enableEncryption;
    private Integer wsQueueCapacity;
    private Consumer<WsConnectionInfo> onConnected;
    private Consumer<WsTaskInfo> onTaskStarted;
    private Consumer<WsSessionInfo> onSessionCreated;
    private Consumer<LastResponse> onTaskFinished;

    private Builder() {}

    public Builder timeout(Duration timeout) {
      this.timeout = timeout;
      return this;
    }

    public Builder maxRetries(Integer maxRetries) {
      this.maxRetries = maxRetries;
      return this;
    }

    public Builder apiKey(String apiKey) {
      this.apiKey = apiKey;
      return this;
    }

    public Builder workspace(String workspace) {
      this.workspace = workspace;
      return this;
    }

    public Builder header(String name, String value) {
      if (this.headers == null) {
        this.headers = new LinkedHashMap<>();
      }
      this.headers.put(name, value);
      return this;
    }

    public Builder headers(Map<String, String> headers) {
      if (headers != null) {
        headers.forEach(this::header);
      }
      return this;
    }

    public Builder enableEncryption(Boolean enableEncryption) {
      this.enableEncryption = enableEncryption;
      return this;
    }

    public Builder wsQueueCapacity(Integer wsQueueCapacity) {
      if (wsQueueCapacity != null && wsQueueCapacity < 0) {
        throw new IllegalArgumentException("wsQueueCapacity must be >= 0");
      }
      this.wsQueueCapacity = wsQueueCapacity;
      return this;
    }

    /** Optional async notification after a new physical WebSocket handshake. */
    public Builder onConnected(Consumer<WsConnectionInfo> callback) {
      this.onConnected = callback;
      return this;
    }

    /** Optional notification per ASR/TTS task, after task-started makes the session ready. */
    public Builder onTaskStarted(Consumer<WsTaskInfo> callback) {
      this.onTaskStarted = callback;
      return this;
    }

    /** Optional Realtime session.created notification; the event remains in events(). */
    public Builder onSessionCreated(Consumer<WsSessionInfo> callback) {
      this.onSessionCreated = callback;
      return this;
    }

    /**
     * Optional async task-finished snapshot; missing/empty usage retains the latest non-empty
     * value.
     */
    public Builder onTaskFinished(Consumer<LastResponse> callback) {
      this.onTaskFinished = callback;
      return this;
    }

    public RequestOptions build() {
      return new RequestOptions(this);
    }
  }
}
