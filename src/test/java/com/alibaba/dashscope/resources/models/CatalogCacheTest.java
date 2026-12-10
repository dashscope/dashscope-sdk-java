// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.models;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.alibaba.dashscope.ClientOptions;
import com.alibaba.dashscope.config.ConfigResolver;
import com.alibaba.dashscope.config.ResolvedConfig;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.QueryParams;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

/** TTL/expiry, oldest-entry eviction, credential fingerprint, and key isolation. */
@ClearEnvironmentVariable(key = "DASHSCOPE_API_KEY")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class CatalogCacheTest {
  private final AtomicLong clock = new AtomicLong(0);
  private final CatalogCache cache = new CatalogCache(60_000L, clock::get);

  private static ResponseEnvelope env() {
    return new ResponseEnvelope(200, Collections.emptyMap(), JsonSupport.readTree("{}"));
  }

  @Test
  void hitWithinTtlAndExpiryAfter() {
    cache.put("k", env());
    assertNotNull(cache.get("k"));
    clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(60_000L));
    assertNull(cache.get("k"));
  }

  @Test
  void evictsOldestWhenFull() {
    for (int i = 0; i < 256; i++) {
      cache.put("k" + i, env());
      clock.addAndGet(1_000_000L);
    }
    cache.put("k256", env());
    assertNull(cache.get("k0"));
    assertNotNull(cache.get("k256"));
    assertNotNull(cache.get("k1"));
  }

  @Test
  void fingerprintIsShortDigestWithoutPlaintext() {
    String fp = CatalogCache.credentialFingerprint("sk-secret-123");
    assertEquals(16, fp.length());
    assertFalse(fp.contains("sk-secret"));
    assertEquals(fp, CatalogCache.credentialFingerprint("sk-secret-123"));
    assertNotEquals(fp, CatalogCache.credentialFingerprint("sk-other"));
  }

  @Test
  void keyIsolatesRegionWorkspaceCredentialAndQueryOrder() {
    ResolvedConfig cfg =
        ConfigResolver.resolve(
            ClientOptions.builder().apiKey("k").region("cn-beijing").workspace("ws").build());
    QueryParams q1 =
        QueryParams.create()
            .add("page_no", "1")
            .add("capabilities", Arrays.asList("TG", "Reasoning"));
    QueryParams q2 =
        QueryParams.create()
            .add("capabilities", Arrays.asList("TG", "Reasoning"))
            .add("page_no", "1");
    assertEquals(
        CatalogCache.key(cfg, q1, "k", "ws"), CatalogCache.key(cfg, q2, "k", "ws")); // 键序无关
    QueryParams q3 =
        QueryParams.create()
            .add("capabilities", Arrays.asList("Reasoning", "TG"))
            .add("page_no", "1");
    assertNotEquals(
        CatalogCache.key(cfg, q1, "k", "ws"), CatalogCache.key(cfg, q3, "k", "ws")); // 值序有关
    assertNotEquals(CatalogCache.key(cfg, q1, "k", "ws"), CatalogCache.key(cfg, q1, "k2", "ws"));
    assertNotEquals(CatalogCache.key(cfg, q1, "k", "ws"), CatalogCache.key(cfg, q1, "k", "ws2"));
    assertFalse(CatalogCache.key(cfg, q1, "sk-plain", "ws").contains("sk-plain"));
  }
}
