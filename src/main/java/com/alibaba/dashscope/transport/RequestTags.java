// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.transport;

/** OkHttp request tags carrying per-call state into application interceptors. */
public final class RequestTags {
  private RequestTags() {}

  /** Marker: SSE / WebSocket-upgrade requests must not be auto-retried (design §6). */
  public static final class NoRetry {
    public static final NoRetry INSTANCE = new NoRetry();

    private NoRetry() {}
  }

  /**
   * Marker: the request must never appear in the network log. Sandbox presigned-upload and
   * data-plane URLs carry credentials in the query string, which header redaction cannot mask.
   */
  public static final class NoLogging {
    public static final NoLogging INSTANCE = new NoLogging();

    private NoLogging() {}
  }

  /** Per-request maxRetries override. */
  public static final class MaxRetries {
    public final int value;

    public MaxRetries(int value) {
      this.value = value;
    }
  }

  /** Functional-area tag for the x-dashscope-sdk-client header (e.g. "aigc", "embeddings"). */
  public static final class Module {
    public final String value;

    public Module(String value) {
      this.value = value;
    }
  }

  /** Per-request auth material resolved from config + RequestOptions overrides. */
  public static final class Auth {
    public final String apiKey;
    public final String workspace;

    public Auth(String apiKey, String workspace) {
      this.apiKey = apiKey;
      this.workspace = workspace;
    }
  }

  /** Per-request encryption material used for both request encryption and response decryption. */
  public static final class Encryption {
    public final EncryptionConfig config;

    public Encryption(EncryptionConfig config) {
      this.config = config;
    }
  }

  /**
   * Suffix appended to the User-Agent (e.g. {@code incremental_to_full/1} for client-side stream
   * accumulation, 2.x parity).
   */
  public static final class UserAgentSuffix {
    public final String value;

    public UserAgentSuffix(String value) {
      this.value = value;
    }
  }
}
