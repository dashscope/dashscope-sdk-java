// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.happyoyster;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.errors.ApiTimeoutException;
import com.alibaba.dashscope.errors.DashScopeException;
import com.alibaba.dashscope.errors.Errors;
import com.alibaba.dashscope.errors.SdkErrorCode;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import com.alibaba.dashscope.types.common.ResponseBase;
import com.alibaba.dashscope.types.happyoyster.DeleteWorldResult;
import com.alibaba.dashscope.types.happyoyster.EndTravelParams;
import com.alibaba.dashscope.types.happyoyster.EndTravelResult;
import com.alibaba.dashscope.types.happyoyster.EnterTravelResult;
import com.alibaba.dashscope.types.happyoyster.HappyOysterValidation;
import com.alibaba.dashscope.types.happyoyster.TravelArtifacts;
import com.alibaba.dashscope.types.happyoyster.TravelListParams;
import com.alibaba.dashscope.types.happyoyster.TravelPage;
import com.alibaba.dashscope.types.happyoyster.TravelStatus;
import com.alibaba.dashscope.types.happyoyster.TravelTicket;
import com.alibaba.dashscope.types.happyoyster.WorldBuildStatus;
import com.alibaba.dashscope.types.happyoyster.WorldCreateResult;
import com.alibaba.dashscope.types.happyoyster.WorldDetail;
import com.alibaba.dashscope.types.happyoyster.WorldListParams;
import com.alibaba.dashscope.types.happyoyster.WorldPage;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/** Shared HappyOyster endpoints, parameterized by mode slug (adventure/directing/acting). */
final class HappyOysterCore {
  static final String MODULE = "happyoyster";
  static final Duration DEFAULT_WAIT_INTERVAL = Duration.ofSeconds(3);
  static final Duration DEFAULT_WAIT_TIMEOUT = Duration.ofSeconds(600);

  private final HttpTransport transport;
  private final String mode;

  HappyOysterCore(HttpTransport transport, String mode) {
    this.transport = transport;
    this.mode = mode;
  }

  boolean raiseOnError() {
    return transport.config().isRaiseOnError();
  }

  Duration defaultTimeout() {
    return transport.config().getTimeout();
  }

  <T extends ResponseBase> T post(
      String path, ObjectNode body, Class<T> type, RequestOptions options) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    // These POSTs mutate state or mint credentials: only an explicit opt-in may replay them.
    if (opts.getMaxRetries() == null) {
      opts = opts.toBuilder().maxRetries(0).build();
    }
    ResponseEnvelope envelope =
        transport.executeUnchecked(
            HappyOysterSupport.endpoint(transport.config(), mode, path), body, MODULE, opts);
    return HappyOysterSupport.unwrap(envelope, type, raiseOnError());
  }

  <T extends ResponseBase> T get(
      String path, Map<String, String> query, Class<T> type, RequestOptions options) {
    ResponseEnvelope envelope =
        transport.executeGetUnchecked(
            HappyOysterSupport.endpoint(transport.config(), mode, path),
            query,
            MODULE,
            options == null ? RequestOptions.NONE : options);
    return HappyOysterSupport.unwrap(envelope, type, raiseOnError());
  }

  WorldCreateResult createWorld(ObjectNode body, RequestOptions options) {
    return post("/worlds", body, WorldCreateResult.class, options);
  }

  WorldBuildStatus getWorldBuildStatus(String encryptedWorldId, RequestOptions options) {
    String id = HappyOysterValidation.requireId(encryptedWorldId, "encryptedWorldId");
    return get(
        "/worlds/build-status", query("encryptedWorldId", id), WorldBuildStatus.class, options);
  }

  TravelTicket getTicket(String encryptedWorldId, RequestOptions options) {
    String id = HappyOysterValidation.requireId(encryptedWorldId, "encryptedWorldId");
    ObjectNode body = JsonBody.object();
    body.put("encryptedWorldId", id);
    return post("/worlds/get-travel-credential", body, TravelTicket.class, options);
  }

  EnterTravelResult enterTravel(
      String ticket, Integer maxExperienceTimeSec, RequestOptions options) {
    String t = HappyOysterValidation.requireId(ticket, "ticket");
    ObjectNode body = JsonBody.object();
    body.put("ticket", t);
    if (maxExperienceTimeSec != null) {
      body.put("maxExperienceTimeSec", maxExperienceTimeSec.intValue());
    }
    return post("/travels/enter-travel", body, EnterTravelResult.class, options);
  }

  TravelStatus getTravelStatus(
      String travelId,
      String clientStreamStatus,
      Long clientStreamStatusTimeMs,
      RequestOptions options) {
    String id = HappyOysterValidation.requireId(travelId, "encryptedTravelId");
    Map<String, String> q = query("encryptedTravelId", id);
    if (clientStreamStatus != null && !clientStreamStatus.trim().isEmpty()) {
      q.put("clientStreamStatus", clientStreamStatus);
    }
    if (clientStreamStatusTimeMs != null) {
      q.put("clientStreamStatusTimeMs", String.valueOf(clientStreamStatusTimeMs.longValue()));
    }
    return get("/travels/status", q, TravelStatus.class, options);
  }

  EndTravelResult endTravel(EndTravelParams params, RequestOptions options) {
    if (params == null) {
      throw new IllegalArgumentException("params must be set");
    }
    String id = HappyOysterValidation.requireId(params.getEncryptedTravelId(), "encryptedTravelId");
    ObjectNode body = JsonBody.object();
    body.put("encryptedTravelId", id);
    if (params.getFailCode() != null) {
      body.put("failCode", params.getFailCode());
    }
    if (params.getUserAgent() != null) {
      body.put("userAgent", params.getUserAgent());
    }
    return post("/travels/end", body, EndTravelResult.class, options);
  }

  WorldDetail getWorld(String encryptedWorldId, RequestOptions options) {
    String id = HappyOysterValidation.requireId(encryptedWorldId, "encryptedWorldId");
    return get("/worlds/detail", query("encryptedWorldId", id), WorldDetail.class, options);
  }

  WorldPage listWorlds(WorldListParams params, RequestOptions options) {
    Map<String, String> q = new LinkedHashMap<>();
    if (params != null) {
      if (params.getPage() != null) {
        q.put("page", String.valueOf(params.getPage().intValue()));
      }
      if (params.getPageSize() != null) {
        q.put("pageSize", String.valueOf(params.getPageSize().intValue()));
      }
      if (params.getStatus() != null) {
        q.put("status", params.getStatus());
      }
    }
    return get("/worlds", q, WorldPage.class, options);
  }

  DeleteWorldResult deleteWorld(String encryptedWorldId, RequestOptions options) {
    String id = HappyOysterValidation.requireId(encryptedWorldId, "encryptedWorldId");
    ObjectNode body = JsonBody.object();
    body.put("encryptedWorldId", id);
    return post("/worlds/delete", body, DeleteWorldResult.class, options);
  }

  TravelPage listTravels(TravelListParams params, RequestOptions options) {
    Map<String, String> q = new LinkedHashMap<>();
    if (params != null) {
      if (params.getPage() != null) {
        q.put("page", String.valueOf(params.getPage().intValue()));
      }
      if (params.getPageSize() != null) {
        q.put("pageSize", String.valueOf(params.getPageSize().intValue()));
      }
      if (params.getStatus() != null) {
        q.put("status", params.getStatus());
      }
      if (params.getEncryptedWorldId() != null) {
        q.put("encryptedWorldId", params.getEncryptedWorldId());
      }
    }
    return get("/travels", q, TravelPage.class, options);
  }

  TravelArtifacts getTravelArtifacts(String travelId, RequestOptions options) {
    String id = HappyOysterValidation.requireId(travelId, "encryptedTravelId");
    return get(
        "/travels/artifacts", query("encryptedTravelId", id), TravelArtifacts.class, options);
  }

  /** Blocking poll until ready; failed raises (or surfaces when raiseOnError=false). */
  WorldBuildStatus waitForWorldReady(
      String encryptedWorldId, Duration interval, Duration timeout, RequestOptions options) {
    String id = HappyOysterValidation.requireId(encryptedWorldId, "encryptedWorldId");
    Duration gap = interval == null ? DEFAULT_WAIT_INTERVAL : interval;
    Duration budget = timeout == null ? DEFAULT_WAIT_TIMEOUT : timeout;
    if (gap.isZero() || gap.isNegative()) {
      throw new IllegalArgumentException("interval must be positive");
    }
    if (budget.isZero() || budget.isNegative()) {
      throw new IllegalArgumentException("timeout must be positive");
    }
    long start = System.nanoTime();
    while (true) {
      long remaining = budget.toNanos() - (System.nanoTime() - start);
      if (remaining <= 0) {
        throw waitTimeout(id, System.nanoTime() - start, null);
      }
      WorldBuildStatus status = poll(id, options, remaining, start, budget);
      if (status.isError()) {
        return status;
      }
      if ("ready".equals(status.getStatus())) {
        return status;
      }
      if ("failed".equals(status.getStatus())) {
        if (raiseOnError()) {
          throw new DashScopeException("world [" + id + "] build failed");
        }
        return status;
      }
      remaining = budget.toNanos() - (System.nanoTime() - start);
      if (remaining <= 0) {
        throw waitTimeout(id, System.nanoTime() - start, null);
      }
      try {
        Thread.sleep(Math.min(gap.toMillis(), Duration.ofNanos(remaining).toMillis()));
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw Errors.connection(
            SdkErrorCode.SDK_CONNECTION_INTERRUPTED, "waiting for world [" + id + "]", e);
      }
    }
  }

  private WorldBuildStatus poll(
      String id, RequestOptions options, long remaining, long start, Duration budget) {
    RequestOptions bounded = boundedOptions(options, remaining);
    try {
      return getWorldBuildStatus(id, bounded);
    } catch (ApiTimeoutException e) {
      if (budget.toNanos() - (System.nanoTime() - start) <= 0) {
        throw waitTimeout(id, System.nanoTime() - start, e);
      }
      throw e;
    }
  }

  RequestOptions boundedOptions(RequestOptions options, long remainingNanos) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    Duration remaining = Duration.ofNanos(Math.max(1_000_000L, remainingNanos));
    Duration configured = opts.getTimeout() != null ? opts.getTimeout() : defaultTimeout();
    Duration bounded = configured.compareTo(remaining) <= 0 ? configured : remaining;
    return opts.toBuilder().timeout(bounded).build();
  }

  static RuntimeException waitTimeout(String id, long elapsedNanos, Throwable cause) {
    return Errors.timeout(
        SdkErrorCode.SDK_TIMEOUT,
        "waiting for world ["
            + id
            + "] after "
            + Duration.ofNanos(Math.max(0L, elapsedNanos)).toMillis()
            + " ms",
        cause);
  }

  private static Map<String, String> query(String key, String value) {
    Map<String, String> q = new LinkedHashMap<>();
    q.put(key, value);
    return q;
  }
}
