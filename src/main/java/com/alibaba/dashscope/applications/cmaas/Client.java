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
import com.alibaba.dashscope.applications.cmaas.model.TransparencyLogConfig;
import com.alibaba.dashscope.applications.cmaas.transparency.RekorV1ServiceConfig;
import com.alibaba.dashscope.applications.cmaas.transparency.TranslogService;
import com.alibaba.dashscope.applications.cmaas.transparency.Transparency;
import com.alibaba.dashscope.applications.cmaas.transparency.TransparencyConstants;
import com.alibaba.dashscope.applications.cmaas.utils.HeaderUtils;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import okhttp3.Headers;

/**
 * The Model Studio CMaaS client for confidential inference.
 *
 * <p>Choosing an entry point:
 *
 * <ul>
 *   <li>{@code Client} (this class) — the typed client, speaking the native DashScope protocol
 *       model.
 *   <li>{@link CmaasProtocolProxy} — multi-format raw-JSON passthrough for proxy/gateway builders
 *       (OpenAI Chat Completions today; OpenAI Responses and Anthropic Messages slot in as method
 *       pairs).
 *   <li>{@link CmaasInterceptor} — transparent CMaaS encryption inside an existing OkHttp pipeline.
 * </ul>
 *
 * <p>{@code CmaasProtocolProxy} and {@code CmaasInterceptor} are views over this client's engine,
 * constructed via their {@code (Client)} constructors; the {@link Client} owns the lifecycle.
 *
 * <p>Internally this is a thin facade over the session engine: requests go through the standard
 * affinity resolution (session headers, then content-based hashing for long requests, pooled shards
 * for short ones) — the same engine the gateway proxies use, so there is one negotiation/recovery
 * implementation instead of two.
 */
public class Client implements AutoCloseable {

  static final String GATEWAY_EXTRA_HEADERS_ENV = "CMAAS_GATEWAY_EXTRA_HEADERS";

  private final SessionManager manager;
  private final String model;
  /**
   * close() takes the write lock so it waits for in-flight chat() calls (the read side) to finish
   * before the engine zeroes session keys — otherwise an in-flight request could keep encrypting
   * with a zeroed key.
   */
  private final java.util.concurrent.locks.ReentrantReadWriteLock closeLock =
      new java.util.concurrent.locks.ReentrantReadWriteLock();

  private Client(SessionManager manager, String model) {
    this.manager = manager;
    this.model = model;
  }

  /** Creates a new CMaaS client for the Model Studio gateway. */
  public static Client create(Options opts) {
    if (opts == null) {
      throw new ValidationException("options are required");
    }
    if (isEmpty(opts.getApiKey())) {
      throw new ValidationException("API key is required");
    }
    // The model may be omitted when the client only backs raw passthrough views
    // (CmaasProtocolProxy/CmaasInterceptor carry their own model per request); chat() requires it.
    return new Client(SessionManager.create(opts), opts.getModel());
  }

  /** Performs an inference request and returns a {@link ChatCompletion}. */
  public ChatCompletion chat(ChatCompletionRequest req) {
    if (isEmpty(model)) {
      throw new ValidationException("model is required (set Options.setModel)");
    }
    closeLock.readLock().lock();
    try {
      return manager.chat(model, null, req);
    } finally {
      closeLock.readLock().unlock();
    }
  }

  /** Closes the client connection, waiting for in-flight requests to finish first. */
  @Override
  public void close() {
    closeLock.writeLock().lock();
    try {
      manager.close();
    } finally {
      closeLock.writeLock().unlock();
    }
  }

  /** Pre-populates the verified-public-key cache (test helper, mirrors Go's addPubKeyCache). */
  void addPubKeyCacheForTest(String pubKeyPem, java.time.Instant verifiedAt) {
    manager.addPubKeyCacheForTest(pubKeyPem, verifiedAt);
  }

  /** Visible for tests: the underlying session manager. */
  SessionManager manager() {
    return manager;
  }

  private static boolean isEmpty(String value) {
    return value == null || value.isEmpty();
  }

  // ------------------------------------------------------------------
  // Helpers shared with SessionManager.create
  // ------------------------------------------------------------------

  static PubKeyCache createPubKeyCache(Duration ttl) {
    Duration effective = ttl;
    if (effective == null) {
      effective = Duration.ofHours(12);
    } else if (effective.isNegative()) {
      return null;
    }
    if (effective.isZero()) {
      effective = Duration.ofHours(12);
    }
    return new PubKeyCache(effective);
  }

  static Headers resolveGatewayExtraHeaders(Map<String, List<String>> optionHeaders) {
    Headers merged;
    try {
      merged = HeaderUtils.parseExtraHeaders(System.getenv(GATEWAY_EXTRA_HEADERS_ENV));
    } catch (IllegalArgumentException e) {
      throw new ValidationException(
          "invalid " + GATEWAY_EXTRA_HEADERS_ENV + ": " + CmaasErrors.message(e));
    }
    if (optionHeaders == null || optionHeaders.isEmpty()) {
      return merged;
    }
    Headers.Builder builder = merged.newBuilder();
    Set<String> seen = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    for (Map.Entry<String, List<String>> entry : optionHeaders.entrySet()) {
      String name = entry.getKey();
      if (name == null || name.isEmpty()) {
        throw new ValidationException("invalid GatewayExtraHeaders: header name is empty");
      }
      if (!HeaderUtils.isValidHttpHeaderName(name)) {
        throw new ValidationException("invalid GatewayExtraHeaders: invalid HTTP header name");
      }
      if (!seen.add(name)) {
        throw new ValidationException(
            "invalid GatewayExtraHeaders: duplicate HTTP header name \"" + name + "\"");
      }
      // Configured values replace env/default values (Go's Del+Add); an empty list removes it.
      builder.removeAll(name);
      List<String> values = entry.getValue();
      if (values == null) {
        continue;
      }
      for (String value : values) {
        try {
          builder.add(name, value);
        } catch (IllegalArgumentException | NullPointerException e) {
          // OkHttp echoes the offending value for non-sensitive headers; keep it out of the error.
          throw new ValidationException(
              "invalid GatewayExtraHeaders: HTTP header \""
                  + name
                  + "\" has an invalid name or value");
        }
      }
    }
    return builder.build();
  }

  static Map<String, TranslogService> newTransparencyServices(Options opts) {
    List<TransparencyLogConfig> configs = opts.getTransparencyLogs();
    if (configs == null || configs.isEmpty()) {
      configs = new ArrayList<>();
      RekorV1ServiceConfig sigstore = new RekorV1ServiceConfig();
      sigstore.setLogUrl(TransparencyConstants.SIGSTORE_REKOR_V1_LOG_URL);
      configs.add(new TransparencyLogConfig(TransparencyConstants.LOG_TYPE_REKOR_V1, sigstore));

      RekorV1ServiceConfig openAnolis = new RekorV1ServiceConfig();
      openAnolis.setLogUrl(TransparencyConstants.OPENANOLIS_REKOR_V1_LOG_URL);
      openAnolis.setRekorV1PubKeyPem(TransparencyConstants.OPENANOLIS_REKOR_V1_PUB_KEY_PEM);
      configs.add(new TransparencyLogConfig(TransparencyConstants.LOG_TYPE_REKOR_V1, openAnolis));
    }

    Map<String, TranslogService> services = new LinkedHashMap<>();
    for (int i = 0; i < configs.size(); i++) {
      TransparencyLogConfig config = configs.get(i);
      if (isEmpty(config.getType())) {
        throw new ValidationException("transparency log[" + i + "]: Type is required");
      }
      TranslogService service;
      try {
        service = Transparency.newTranslogService(config.getType(), config.getConfig());
      } catch (RuntimeException e) {
        throw new ValidationException(
            "transparency log[" + i + "] " + config.getType() + ": " + CmaasErrors.message(e));
      }
      if (isEmpty(service.url())) {
        throw new ValidationException(
            "transparency log[" + i + "] " + config.getType() + ": URL is required");
      }
      String id =
          Negotiation.KeyNegotiationVerifier.serviceKey(
              service.type(), Negotiation.trimRight(service.url(), "/"));
      if (services.containsKey(id)) {
        throw new ValidationException(
            "transparency log["
                + i
                + "]: duplicate type \""
                + service.type()
                + "\" and URL \""
                + service.url()
                + "\"");
      }
      services.put(id, service);
    }
    return services;
  }
}
