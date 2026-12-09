// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import com.alibaba.dashscope.config.ConfigResolver;
import com.alibaba.dashscope.errors.DashScopeException;
import com.alibaba.dashscope.types.models.Model;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.LoggerFactory;

/**
 * Explicit cross-region model discovery (opt-in). Probes each supplied per-region client's catalog
 * for one model id and aggregates availability; a failed probe is recorded as an error entry and
 * never aborts the walk.
 *
 * <p>Discovery only: this router does not route inference requests and performs no automatic
 * cross-region fallback. Each map key must be a safe DNS label equal to that client's own
 * configured region — region/workspace/key are one config unit.
 */
public final class RegionRouter {
  static final String CROSS_BORDER_NOTICE =
      "RegionRouter performs cross-region model discovery, which may involve cross-border data "
          + "transfer. Cross-border data compliance is the user's sole responsibility: you must "
          + "ensure compliance with all applicable data-export, residency and privacy laws before "
          + "enabling it.";

  private final Map<String, DashScopeClient> clients;
  private final RouterModels models;

  public RegionRouter(Map<String, DashScopeClient> clients, boolean allowCrossRegion) {
    gate(allowCrossRegion);
    requireClients(clients);
    LinkedHashMap<String, DashScopeClient> copy = new LinkedHashMap<>();
    for (Map.Entry<String, DashScopeClient> e : clients.entrySet()) {
      String region = e.getKey();
      DashScopeClient client = e.getValue();
      requireRegionKey(region);
      if (client == null) {
        throw new IllegalArgumentException("clients['" + region + "'] is null");
      }
      requireRegionMatch(region, client.config().getRegion());
      copy.put(region, client);
    }
    this.clients = Collections.unmodifiableMap(copy);
    this.models = new RouterModels(this.clients);
  }

  public RouterModels models() {
    return models;
  }

  /** Catalog discovery surface bound to this router's per-region clients. */
  public static final class RouterModels {
    private final Map<String, DashScopeClient> clients;

    private RouterModels(Map<String, DashScopeClient> clients) {
      this.clients = clients;
    }

    public ModelAvailability availableRegions(String model) {
      return availableRegions(model, null, false);
    }

    /**
     * Probe every region sequentially; {@code timeout} bounds each catalog read (null = client
     * default) and {@code refresh} bypasses the catalog cache lookup.
     */
    public ModelAvailability availableRegions(String model, Duration timeout, boolean refresh) {
      requireModel(model);
      LinkedHashMap<String, RegionModelInfo> acc = new LinkedHashMap<>();
      for (Map.Entry<String, DashScopeClient> e : clients.entrySet()) {
        acc.put(e.getKey(), probe(e.getKey(), e.getValue(), model, timeout, refresh));
      }
      return new ModelAvailability(model, acc);
    }

    private static RegionModelInfo probe(
        String region, DashScopeClient client, String model, Duration timeout, boolean refresh) {
      try {
        Model entry = client.models().findCatalogModel(model, timeout, refresh);
        return new RegionModelInfo(region, entry != null, entry, null);
      } catch (DashScopeException e) {
        return new RegionModelInfo(region, false, null, e.getCode() + ": " + e.getMessage());
      }
    }
  }

  static void gate(boolean allowCrossRegion) {
    if (!allowCrossRegion) {
      throw new IllegalArgumentException(
          "cross-region discovery is disabled by default. Pass allowCrossRegion=true to opt in. "
              + CROSS_BORDER_NOTICE);
    }
    LoggerFactory.getLogger(RegionRouter.class).warn(CROSS_BORDER_NOTICE);
  }

  static void requireClients(Map<String, ?> clients) {
    if (clients == null || clients.isEmpty()) {
      throw new IllegalArgumentException("RegionRouter requires at least one per-region client");
    }
  }

  static void requireRegionKey(String region) {
    if (!ConfigResolver.isSafeRegionLabel(region)) {
      throw new IllegalArgumentException(
          "clients key '"
              + region
              + "' is not a valid region: expected a lowercase DNS label (letters, digits,"
              + " hyphens), e.g. 'cn-beijing'");
    }
  }

  static void requireRegionMatch(String key, String clientRegion) {
    if (!key.equals(clientRegion)) {
      throw new IllegalArgumentException(
          "clients['"
              + key
              + "'] is configured for region '"
              + clientRegion
              + "'; the key must match the client's own region (region/workspace/key are one"
              + " config unit)");
    }
  }

  static void requireModel(String model) {
    if (model == null || model.trim().isEmpty()) {
      throw new IllegalArgumentException("model must be a non-empty model id");
    }
  }
}
